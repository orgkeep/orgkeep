package org.orgkeep.components.organisation.realign;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.mockito.InjectSpy;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.admin.client.resource.GroupResource;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.Mockito;
import org.orgkeep.api.CatalogService;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.ProductService;
import org.orgkeep.api.RealignService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.TeamService;
import org.orgkeep.api.UserGroupService;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.exceptions.ResourceBusyException;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.AssignProductRequest;
import org.orgkeep.api.model.CreateCatalogRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateProductRequest;
import org.orgkeep.api.model.CreateUserGroupRequest;
import org.orgkeep.api.model.Feature;
import org.orgkeep.api.model.GrantProductRequest;
import org.orgkeep.api.model.QuotaCycle;
import org.orgkeep.api.model.RealignReport;
import org.orgkeep.api.model.RealignWarning;
import org.orgkeep.api.model.RealignWarningCode;
import org.orgkeep.api.model.RealignedGroup;
import org.orgkeep.api.model.RoleRef;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockMode;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.ResourceLocks;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.repository.keycloak.KeycloakClients;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;

/**
 * The realign of an organisation against the Keycloak of Dev Services: the org is set up through the services, then
 * "console" changes are made straight on the groups with the admin of master, then the realign is asked. One realm for
 * the whole class; the fixture is rebuilt before every test.
 * <p>
 * Setup: catalog "prod" with the product "shop-repository" (features search and dig), assigned to the orgs "acme" and
 * "other" (1000 a month, search bought), each with a team "sales" giving it. Paul is in acme's sales.
 * <p>
 * Drift made on "acme" (see {@link #drift}): on sales, the product role removed, the feature role dig (not bought)
 * added, a pool edited, an attribute and a subgroup added, a realm role and a role of another org mapped; the root
 * group gets a realm role; the group admin loses org-admin.
 */
@Slf4j
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RealignServiceTest {
    private static final String ORG = "acme";
    private static final String OTHER = "other";
    private static final String PRODUCT = "shop-repository";
    private static final String PASSWORD = "password";
    private static final String SALES = "/acme/user-groups/sales";

    @Inject RealmProvisioner realmProvisioner;
    @Inject CatalogService catalogService;
    @Inject ProductService productService;
    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject UserGroupService userGroupService;
    @Inject RealignService realignService;
    @Inject TeamService teamService;
    @Inject ResourceLocks locks;
    @InjectSpy KeycloakClients clients;
    @InjectSpy OrgSnapshotReader reader;

    @ConfigProperty(name = "quarkus.keycloak.admin-client.server-url")
    String keycloakUrl;

    private TestRealm testRealm;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
    }

    @BeforeEach
    void setUpFixture() {
        String realm = realm();
        realmProvisioner.ensureDefaults(realm);
        enablePasswordGrant();
        catalogService.create(realm, new CreateCatalogRequest("prod", "Production", null));
        productService.create(realm, "prod", new CreateProductRequest(PRODUCT, "Shop repository", null,
                List.of(new Feature("search", null), new Feature("dig", null)), List.of()));
        for (String org : List.of(ORG, OTHER)) {
            orgService.create(realm, new CreateOrgRequest(org, Set.of(), null, null));
            productService.assign(realm, org, "prod", PRODUCT,
                    new AssignProductRequest(1000L, QuotaCycle.MONTHLY, List.of("search"), Map.of()));
            userGroupService.create(realm, org, new CreateUserGroupRequest("sales"));
            teamService.grantProduct(realm, org, "sales", "prod", PRODUCT, GrantProductRequest.allFeatures());
        }
        String paulId = member("paul");
        userGroupService.addMember(realm, ORG, "sales", paulId);
    }

    @AfterEach
    void cleanUp() {
        for (String org : List.of(ORG, OTHER)) {
            try {
                orgService.delete(realm(), org);
            } catch (OrgNotFoundException ignored) {
                // not created by this test
            }
        }
        for (var catalog : catalogService.list(realm())) {
            for (var product : productService.list(realm(), catalog.name())) {
                productService.delete(realm(), catalog.name(), product.name());
            }
            catalogService.delete(realm(), catalog.name());
        }
        testRealm.resource().users().list(0, 1000)
                .forEach(user -> testRealm.resource().users().get(user.getId()).remove());
        try {
            testRealm.resource().roles().deleteRole("foreign");
        } catch (WebApplicationException ignored) {
            // not created by this test
        }
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    @Test
    void anOrgNothingChangedOnHasNothingToRealign() {
        RealignReport report = realignService.realign(realm(), ORG, true);

        assertTrue(report.groups().isEmpty(), report.toString());
        assertTrue(report.warnings().isEmpty());
        assertFalse(report.applied());
    }

    @Test
    void aDryRunReportsTheChangesAndWritesNothing() {
        drift(ORG);
        State before = state(ORG);

        RealignReport report = realignService.realign(realm(), ORG, true);

        assertFalse(report.applied());
        assertEquals(expectedGroups(), report.groups());
        assertEquals(List.of(new RealignWarning(SALES + "/interns", RealignWarningCode.SUBGROUP, null)), report.warnings());
        assertEquals(before, state(ORG));
    }

    @Test
    void anApplyDoesWhatTheDryRunSaidAndASecondOneHasNothingLeftToDo() {
        drift(ORG);
        RealignReport dryRun = realignService.realign(realm(), ORG, true);

        RealignReport applied = realignService.realign(realm(), ORG, false);

        assertTrue(applied.applied());
        assertEquals(dryRun.groups(), applied.groups());
        assertEquals(dryRun.warnings(), applied.warnings());
        // what Keycloak holds now
        assertEquals(Set.of("prod/shop-repository", "prod/shop-repository:search"), roles(SALES));
        assertEquals(Set.of("grant:prod:shop-repository", "prod.shop-repository.quotas"),
                group(SALES).toRepresentation().getAttributes().keySet());
        assertEquals(Set.of("org-acme/org-admin"), roles("/acme/user-groups/admin"));
        assertEquals(Set.of(), roles("/acme"));
        assertEquals(Set.of(), roles("/acme/owners"));
        assertEquals(Set.of(), roles("/acme/service-accounts"));
        // the subgroup is never deleted
        assertEquals(1, group(SALES).getSubGroups(0, 10, false).size());

        // what the org negotiated, written on the assignment group, is a source of truth: untouched
        assertEquals(List.of("search"), group("/acme/catalogs/prod/" + PRODUCT).toRepresentation().getAttributes()
                .get("bought-features"));
        RealignReport second = realignService.realign(realm(), ORG, false);
        assertTrue(second.groups().isEmpty(), second.toString());
        assertEquals(dryRun.warnings(), second.warnings());
    }

    @Test
    void theTokenOfAMemberHoldsExactlyWhatOrgkeepWritesAfterTheApply() throws Exception {
        drift(ORG);

        realignService.realign(realm(), ORG, false);

        JsonNode claims = logIn("paul", "openid prod");
        assertEquals(Set.of(PRODUCT, PRODUCT + ":search"), strings(claims.at("/resource_access/prod/roles")));
        assertTrue(claims.at("/resource_access/org-other").isMissingNode(), claims.toString());
        assertFalse(strings(claims.at("/realm_access/roles")).contains("foreign"), claims.toString());
        assertTrue(claims.at("/org/contract_id").isMissingNode(), claims.toString());
        assertEquals(Set.of("/"), claims.at("/prod.shop-repository/quotas").findValues("pool").stream()
                .map(JsonNode::asText).collect(Collectors.toSet()));
    }

    // a manager role is on the user, which the realign never reads: it survives. The same role mapped on a team group
    // (the console) would make every member of the team a manager: it is revoked and reported
    @Test
    void aManagerRoleOnATeamGroupIsRevokedAndTheManagersOfTheUsersAreKept() {
        String paulId = testRealm.resource().users().search("paul").get(0).getId();
        userGroupService.addManager(realm(), ORG, "sales", paulId);
        mapClientRole(SALES, "org-" + ORG, "team-manager:sales");
        assertEquals(Set.of("prod/shop-repository", "prod/shop-repository:search", "org-acme/team-manager:sales"), roles(SALES));

        RealignReport report = realignService.realign(realm(), ORG, false);

        RealignedGroup sales = report.groups().stream().filter(group -> SALES.equals(group.path())).findFirst().orElseThrow();
        assertEquals(List.of(new RoleRef("org-" + ORG, "team-manager:sales")), sales.rolesRevoked());
        assertFalse(roles(SALES).contains("org-acme/team-manager:sales"));
        assertEquals(Set.of("team-manager:sales"), testRealm.resource().users().get(paulId).roles()
                .clientLevel(clientUuid("org-" + ORG)).listAll().stream().map(RoleRepresentation::getName)
                .filter(name -> name.startsWith("team-manager:")).collect(Collectors.toSet()));
        assertTrue(realignService.realign(realm(), ORG, false).groups().isEmpty());
    }

    // the test client of Keycloak is an admin of master and can remove anything: Keycloak's refusal (spike, 403 for
    // realm-admin and impersonation, whole call refused) is simulated on the revoke of realm-admin
    @Test
    void aRoleKeycloakRefusesToRemoveIsAWarningAndTheOthersAreStillRemoved() {
        String realmManagement = clientUuid("realm-management");
        mapClientRole(SALES, "realm-management", "realm-admin");
        mapClientRole(SALES, "realm-management", "view-users");
        Mockito.doAnswer(invocation -> {
            Collection<RoleRepresentation> roles = invocation.getArgument(3);
            if (roles.stream().anyMatch(role -> "realm-admin".equals(role.getName()))) {
                throw new WebApplicationException(Response.status(403).build());
            }
            return invocation.callRealMethod();
        }).when(clients).revokeFromGroup(eq(realm()), eq(realmManagement), anyString(), anyCollection());

        RealignReport report = realignService.realign(realm(), ORG, false);

        assertEquals(List.of(new RealignWarning(SALES, RealignWarningCode.ROLE_NOT_REMOVABLE,
                new RoleRef("realm-management", "realm-admin"))), report.warnings());
        RealignedGroup sales = report.groups().get(0);
        assertEquals(List.of(new RoleRef("realm-management", "view-users")), sales.rolesRevoked());
        assertEquals(Set.of("realm-management/realm-admin", "prod/shop-repository", "prod/shop-repository:search"), roles(SALES));
    }

    // Keycloak refuses a batch because of one role (403): the batch is retried one role per call
    @Test
    void aRefusedBatchIsRetriedOneRoleAtATimeAndOnlyTheRefusedRoleIsAWarning() {
        String foreign = clientUuid("org-other");
        mapClientRole(SALES, "org-other", "org-admin");
        mapClientRole(SALES, "org-other", "org-user");
        Mockito.doAnswer(invocation -> {
            Collection<RoleRepresentation> roles = invocation.getArgument(3);
            if (roles.stream().anyMatch(role -> "org-admin".equals(role.getName()))) {
                throw new WebApplicationException(Response.status(403).build());
            }
            return invocation.callRealMethod();
        }).when(clients).revokeFromGroup(eq(realm()), eq(foreign), anyString(), anyCollection());

        RealignReport report = realignService.realign(realm(), ORG, false);

        assertEquals(List.of(new RealignWarning(SALES, RealignWarningCode.ROLE_NOT_REMOVABLE,
                new RoleRef("org-other", "org-admin"))), report.warnings());
        assertEquals(List.of(new RoleRef("org-other", "org-user")), report.groups().get(0).rolesRevoked());
        assertEquals(Set.of("org-other/org-admin", "prod/shop-repository", "prod/shop-repository:search"), roles(SALES));
    }

    @Test
    void anotherOrgIsNeverTouched() {
        drift(ORG);
        drift(OTHER);
        State other = state(OTHER);

        realignService.realign(realm(), ORG, false);

        assertEquals(other, state(OTHER));
        assertTrue(group("/other/user-groups/sales").toRepresentation().getAttributes().containsKey("attr.contract_id"));
    }

    @Test
    void anUnknownOrgIsNotFound() {
        assertThrowsExactly(OrgNotFoundException.class, () -> realignService.realign(realm(), "nobody", true));
        assertThrowsExactly(OrgNotFoundException.class, () -> realignService.realign(realm(), "nobody", false));
    }

    // ---- locks ----

    // a team write holds ORG shared: the apply is refused at once, the dry run reads freely
    @Test
    void anApplyIsRefusedWhileATeamWriteHoldsTheOrgAndADryRunIsNot() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (LockHolder holder = new LockHolder(executor, LockRequest.org(realm(), ORG, LockMode.SHARED))) {
            assertThrowsExactly(ResourceBusyException.class, () -> realignService.realign(realm(), ORG, false));
            assertFalse(realignService.realign(realm(), ORG, true).applied());
        } finally {
            executor.shutdownNow();
        }
        assertTrue(realignService.realign(realm(), ORG, false).applied());
    }

    // the job of #22 holds ORG exclusive
    @Test
    void anApplyIsRefusedWhileAJobHoldsTheOrgExclusivelyAndADryRunIsNot() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (LockHolder holder = new LockHolder(executor, LockRequest.org(realm(), ORG, LockMode.EXCLUSIVE))) {
            assertThrowsExactly(ResourceBusyException.class, () -> realignService.realign(realm(), ORG, false));
            assertFalse(realignService.realign(realm(), ORG, true).applied());
        } finally {
            executor.shutdownNow();
        }
    }

    // the snapshot is read under the lock: a team write during the apply waits max-wait, then is refused
    @Test
    void aTeamWriteDuringAnApplyIsRefused() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Mockito.doAnswer(invocation -> {
            inside.countDown();
            release.await();
            return invocation.callRealMethod();
        }).doCallRealMethod().when(reader).read(anyString(), anyString());

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<RealignReport> apply = executor.submit(() -> realignService.realign(realm(), ORG, false));
            assertTrue(inside.await(30, TimeUnit.SECONDS));

            assertThrowsExactly(ResourceBusyException.class,
                    () -> userGroupService.create(realm(), ORG, new CreateUserGroupRequest("late")));

            release.countDown();
            assertTrue(apply.get(60, TimeUnit.SECONDS).applied());
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
        userGroupService.create(realm(), ORG, new CreateUserGroupRequest("late"));
    }

    // ---- fixtures ----

    private String realm() {
        return testRealm.name();
    }

    private List<RealignedGroup> expectedGroups() {
        return List.of(
                new RealignedGroup("/acme", List.of(), List.of(new RoleRef(null, "foreign")), List.of(), List.of()),
                new RealignedGroup("/acme/service-accounts", List.of(), List.of(new RoleRef("org-acme", "org-admin")),
                        List.of(), List.of()),
                new RealignedGroup("/acme/owners", List.of(), List.of(new RoleRef(null, "foreign")), List.of(), List.of()),
                new RealignedGroup("/acme/user-groups/admin", List.of(new RoleRef("org-acme", "org-admin")), List.of(),
                        List.of(), List.of()),
                new RealignedGroup(SALES, List.of(new RoleRef("prod", PRODUCT)),
                        List.of(new RoleRef(null, "foreign"), new RoleRef("org-other", "org-admin"),
                                new RoleRef("prod", PRODUCT + ":dig")),
                        List.of("prod.shop-repository.quotas"), List.of("attr.contract_id")));
    }

    /** What the console of a realm owner could do wrong on the org, straight on the groups. */
    private void drift(String org) {
        if (testRealm.resource().roles().list().stream().noneMatch(role -> "foreign".equals(role.getName()))) {
            RoleRepresentation foreign = new RoleRepresentation();
            foreign.setName("foreign");
            testRealm.resource().roles().create(foreign);
        }
        String sales = "/" + org + "/user-groups/sales";
        String foreignOrg = org.equals(ORG) ? "org-other" : "org-acme";
        unmapClientRole(sales, "prod", PRODUCT);
        mapClientRole(sales, "prod", PRODUCT + ":dig");
        mapRealmRole(sales, "foreign");
        mapClientRole(sales, foreignOrg, "org-admin");
        mapRealmRole("/" + org, "foreign");
        mapRealmRole("/" + org + "/owners", "foreign");
        mapClientRole("/" + org + "/service-accounts", "org-" + org, "org-admin");
        unmapClientRole("/" + org + "/user-groups/admin", "org-" + org, "org-admin");

        GroupRepresentation team = group(sales).toRepresentation();
        Map<String, List<String>> attributes = new java.util.HashMap<>(team.getAttributes());
        attributes.put("prod.shop-repository.quotas", List.of("{\"pool\":\"/\",\"quota\":1,\"cycle\":\"daily\"}"));
        attributes.put("attr.contract_id", List.of("secret-1234"));
        team.setAttributes(attributes);
        group(sales).update(team);

        GroupRepresentation interns = new GroupRepresentation();
        interns.setName("interns");
        group(sales).subGroup(interns).close();
    }

    private GroupResource group(String path) {
        return testRealm.resource().groups().group(testRealm.resource().getGroupByPath(path).getId());
    }

    private String clientUuid(String clientId) {
        return testRealm.resource().clients().findByClientId(clientId).get(0).getId();
    }

    private void mapClientRole(String path, String clientId, String role) {
        String uuid = clientUuid(clientId);
        group(path).roles().clientLevel(uuid).add(
                List.of(testRealm.resource().clients().get(uuid).roles().get(role).toRepresentation()));
    }

    private void unmapClientRole(String path, String clientId, String role) {
        String uuid = clientUuid(clientId);
        group(path).roles().clientLevel(uuid).remove(
                List.of(testRealm.resource().clients().get(uuid).roles().get(role).toRepresentation()));
    }

    private void mapRealmRole(String path, String role) {
        group(path).roles().realmLevel().add(List.of(testRealm.resource().roles().get(role).toRepresentation()));
    }

    /** Role mappings of the group as "client/role", "role" for a realm role. */
    private Set<String> roles(String path) {
        Set<String> names = new HashSet<>();
        var all = group(path).roles().getAll();
        // Keycloak sends null rather than an empty list or map
        if (all.getRealmMappings() != null) {
            all.getRealmMappings().forEach(role -> names.add(role.getName()));
        }
        if (all.getClientMappings() != null) {
            all.getClientMappings().forEach((clientId, mappings) ->
                    mappings.getMappings().forEach(role -> names.add(clientId + "/" + role.getName())));
        }
        return names;
    }

    /** Everything a realign reads or writes on an org, to tell that nothing moved. */
    private record State(Map<String, Set<String>> roles, Map<String, Map<String, List<String>>> attributes) { }

    private State state(String org) {
        Map<String, Set<String>> roles = new java.util.TreeMap<>();
        Map<String, Map<String, List<String>>> attributes = new java.util.TreeMap<>();
        for (String path : List.of("/" + org, "/" + org + "/user-groups", "/" + org + "/user-groups/admin",
                "/" + org + "/user-groups/users", "/" + org + "/user-groups/sales", "/" + org + "/catalogs",
                "/" + org + "/catalogs/prod", "/" + org + "/catalogs/prod/" + PRODUCT,
                "/" + org + "/owners", "/" + org + "/service-accounts")) {
            roles.put(path, roles(path));
            attributes.put(path, group(path).toRepresentation().getAttributes());
        }
        return new State(roles, attributes);
    }

    private void enablePasswordGrant() {
        var all = testRealm.resource().clients();
        String uuid = all.findByClientId(realm()).get(0).getId();
        ClientRepresentation client = all.get(uuid).toRepresentation();
        client.setDirectAccessGrantsEnabled(true);
        all.get(uuid).update(client);
    }

    private String member(String username) {
        UserRepresentation user = new UserRepresentation();
        user.setUsername(username);
        user.setEmail(username + "@acme.test");
        user.setEmailVerified(true);
        user.setFirstName(username);
        user.setLastName("Test");
        user.setEnabled(true);
        CredentialRepresentation credential = new CredentialRepresentation();
        credential.setType(CredentialRepresentation.PASSWORD);
        credential.setValue(PASSWORD);
        credential.setTemporary(false);
        user.setCredentials(List.of(credential));
        testRealm.createUser(user);
        return memberService.add(realm(), ORG, new AddMemberRequest(user.getEmail(), user.getFirstName(), user.getLastName())).id();
    }

    private JsonNode logIn(String username, String scope) throws Exception {
        String form = Map.of("grant_type", "password", "client_id", realm(), "username", username,
                        "password", PASSWORD, "scope", scope)
                .entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create(keycloakUrl + "/realms/" + realm() + "/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<String> response;
        try (HttpClient http = HttpClient.newHttpClient()) {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        }
        assertEquals(200, response.statusCode(), response.body());
        String token = new ObjectMapper().readTree(response.body()).path("access_token").asText();
        return new ObjectMapper().readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
    }

    private static Set<String> strings(JsonNode node) {
        Set<String> values = new HashSet<>();
        if (node.isArray()) {
            node.forEach(element -> values.add(element.asText()));
        } else if (!node.isMissingNode()) {
            values.add(node.asText());
        }
        return values;
    }

    /** Takes a lock on its own thread and keeps it until closed, so the test thread really finds it held. */
    private final class LockHolder implements AutoCloseable {
        private final CountDownLatch release = new CountDownLatch(1);
        private final Future<?> held;

        LockHolder(ExecutorService executor, LockRequest request) throws Exception {
            CountDownLatch taken = new CountDownLatch(1);
            held = executor.submit(() -> {
                try (HeldLocks ignored = locks.acquire(request)) {
                    taken.countDown();
                    release.await();
                }
                return null;
            });
            assertTrue(taken.await(30, TimeUnit.SECONDS));
        }

        @Override
        public void close() throws Exception {
            release.countDown();
            held.get(30, TimeUnit.SECONDS);
        }
    }
}
