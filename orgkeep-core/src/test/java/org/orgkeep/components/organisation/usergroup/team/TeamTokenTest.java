package org.orgkeep.components.organisation.usergroup.team;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.orgkeep.api.CatalogRoleService;
import org.orgkeep.api.CatalogService;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.ProductService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.TeamService;
import org.orgkeep.api.UserGroupService;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.AssignProductRequest;
import org.orgkeep.api.model.CreateCatalogRequest;
import org.orgkeep.api.model.CreateCatalogRoleRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateProductRequest;
import org.orgkeep.api.model.CreateUserGroupRequest;
import org.orgkeep.api.model.Feature;
import org.orgkeep.api.model.FeatureQuota;
import org.orgkeep.api.model.GrantProductRequest;
import org.orgkeep.api.model.ParamDefinition;
import org.orgkeep.api.model.ParamType;
import org.orgkeep.api.model.QuotaCycle;
import org.orgkeep.api.model.QuotaLimit;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.model.TeamFeatureQuota;
import org.orgkeep.fixtures.CatalogClaims;
import org.orgkeep.fixtures.TestRealm;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real tokens on the whole model (the native engine: rights written ahead on the teams, read by native mappers):
 * everything is set up through the
 * services of the core, as the API would, then tokens are asked to Keycloak. No mock: what is checked is what
 * Keycloak really issues from the role mappings and attributes written on the teams.
 * <p>
 * The login client is the real one (provisioned by RealmProvisioner, fullScopeAllowed=false), with the password grant
 * turned on for the test as DemoSeeder does. Setup, the example with several environments:
 * <ul>
 *   <li>catalogs "prod" and "sandbox", optional scopes of the login client;</li>
 *   <li>"shop-repository" in prod (features search and dig, parameter region), assigned to acme: 1000 a month, search bought;</li>
 *   <li>catalog roles "searcher" (grantable) and "anonymous" (reserved to the realm owner);</li>
 *   <li>Paul is in "ops" (the product, every feature bought, quota of team 300, searcher) and "analysts" (the product
 *       without feature, no quota); Claire is in no team giving anything.</li>
 * </ul>
 * <p>
 * One realm for the whole class (@BeforeAll); the fixture is rebuilt before every test (@BeforeEach) and torn
 * down after it (@AfterEach).
 */
@Slf4j
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TeamTokenTest {
    private static final String ORG = "acme";
    private static final String PRODUCT = "shop-repository";
    private static final String BILLING = "billing";
    private static final String PASSWORD = "password";

    @Inject RealmProvisioner realmProvisioner;
    @Inject CatalogService catalogService;
    @Inject ProductService productService;
    @Inject CatalogRoleService catalogRoleService;
    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject UserGroupService userGroupService;
    @Inject TeamService teamService;

    @ConfigProperty(name = "quarkus.keycloak.admin-client.server-url")
    String keycloakUrl;

    private TestRealm testRealm;
    private String paulId;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
    }

    @BeforeEach
    void setUpFixture() {
        String realm = testRealm.name();
        realmProvisioner.ensureDefaults(realm);
        enablePasswordGrant();

        catalogService.create(realm, new CreateCatalogRequest("prod", "Production", null));
        catalogService.create(realm, new CreateCatalogRequest("sandbox", "Sandbox", null));
        productService.create(realm, "prod", new CreateProductRequest(PRODUCT, "Shop repository", null,
                List.of(new Feature("search", null), new Feature("dig", null)),
                List.of(new ParamDefinition("region", ParamType.ENUM, true, "eu", List.of("eu", "us")))));
        catalogRoleService.create(realm, "prod", new CreateCatalogRoleRequest("searcher", null, null, true));
        catalogRoleService.create(realm, "prod", new CreateCatalogRoleRequest("anonymous", null, null, false));

        orgService.create(realm, new CreateOrgRequest(ORG, Set.of(), null, null));
        assign(List.of("search"));

        paulId = member("paul");
        member("claire");
        userGroupService.create(realm, ORG, new CreateUserGroupRequest("ops"));
        userGroupService.create(realm, ORG, new CreateUserGroupRequest("analysts"));
        teamService.grantProduct(realm, ORG, "ops", "prod", PRODUCT, new GrantProductRequest(null, 300L, null));
        teamService.grantCatalogRole(realm, ORG, "ops", "prod", "searcher");
        teamService.grantProduct(realm, ORG, "analysts", "prod", PRODUCT, new GrantProductRequest(List.of(), null, null));
        userGroupService.addMember(realm, ORG, "ops", paulId);
        userGroupService.addMember(realm, ORG, "analysts", paulId);
    }

    @AfterEach
    void cleanUp() {
        try {
            orgService.delete(testRealm.name(), ORG);
        } catch (OrgNotFoundException ignored) {
            // not created by this test
        }
        for (var catalog : catalogService.list(testRealm.name())) {
            for (var product : productService.list(testRealm.name(), catalog.name())) {
                productService.delete(testRealm.name(), catalog.name(), product.name());
            }
            for (var role : catalogRoleService.list(testRealm.name(), catalog.name())) {
                catalogRoleService.delete(testRealm.name(), catalog.name(), role.name());
            }
            catalogService.delete(testRealm.name(), catalog.name());
        }
        testRealm.resource().users().list(0, 1000)
                .forEach(user -> testRealm.resource().users().get(user.getId()).remove());
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    // the full picture: roles in resource_access, catalog in aud, two pools (the org one only once), parameters
    @Test
    void withTheScopeOfTheCatalog() throws Exception {
        JsonNode claims = logIn("paul", "openid prod");
        log.info("Token of paul with scope=prod: {}", claims.toPrettyString());

        assertEquals(Set.of(PRODUCT, PRODUCT + ":search", "searcher"), strings(claims.at("/resource_access/prod/roles")));
        assertTrue(strings(claims.path("aud")).contains("prod"), claims.path("aud").toString());
        JsonNode quotas = claims.at("/prod.shop-repository/quotas");
        // ops and analysts both carry the pool of the org: Keycloak keeps it once
        assertEquals(2, quotas.size(), quotas.toString());
        // pools relative to the org: "/" its root, "/ops" the team
        assertEquals(Set.of("/", "/ops"), pools(quotas));
        assertEquals("eu", claims.at("/prod.shop-repository/params/region").asText());
    }

    // without the scope, nothing of the catalog; the roles of the org stay (read by the API of the core)
    @Test
    void withoutTheScopeOfTheCatalog() throws Exception {
        JsonNode claims = logIn("paul", "openid");

        assertTrue(claims.at("/resource_access/prod").isMissingNode(), claims.toString());
        assertTrue(CatalogClaims.of(claims, "prod").isEmpty(), claims.toString());
        assertFalse(claims.at("/resource_access/org-acme").isMissingNode(), claims.toString());
    }

    // a member in no team giving a product: no catalog in the token, even with its scope
    @Test
    void aMemberWithoutProduct() throws Exception {
        JsonNode claims = logIn("claire", "openid prod");

        assertTrue(claims.at("/resource_access/prod").isMissingNode(), claims.toString());
        assertTrue(CatalogClaims.of(claims, "prod").isEmpty(), claims.toString());
    }

    // dig is not bought: absent. Bought later, it reaches the token through ops ("every feature bought")
    @Test
    void aFeatureBoughtLaterReachesTheToken() throws Exception {
        assertFalse(strings(logIn("paul", "openid prod").at("/resource_access/prod/roles")).contains(PRODUCT + ":dig"));

        assign(List.of("search", "dig"));

        assertTrue(strings(logIn("paul", "openid prod").at("/resource_access/prod/roles")).contains(PRODUCT + ":dig"));
    }

    // the scope of a catalog where the org has nothing: Keycloak gives a token without it, no error
    @Test
    void theScopeOfACatalogWithoutAssignment() throws Exception {
        JsonNode claims = logIn("paul", "openid sandbox");

        assertTrue(claims.at("/resource_access/sandbox").isMissingNode(), claims.toString());
        assertTrue(CatalogClaims.of(claims, "sandbox").isEmpty(), claims.toString());
    }

    // a reserved catalog role, given directly by the realm owner
    @Test
    void aReservedRoleGivenByTheRealmOwner() throws Exception {
        catalogRoleService.grant(testRealm.name(), "prod", "anonymous", paulId);

        assertTrue(strings(logIn("paul", "openid prod").at("/resource_access/prod/roles")).contains("anonymous"));
    }

    // --- a metered product: "billing" in prod (read, stats, search and dig metered), acme bought stats and search (200 a day).
    // accounting gives every feature bought, sales gives stats and search, readers gives stats only.
    // Emma is in accounting and sales, Stan in readers

    // no access role, the features as roles, an object per metered feature with its pools, the org pool once
    @Test
    void aMeteredProduct() throws Exception {
        setUpBilling();

        JsonNode claims = logIn("emma", "openid prod");
        log.info("Token of emma with scope=prod: {}", claims.toPrettyString());

        Set<String> roles = strings(claims.at("/resource_access/prod/roles"));
        assertEquals(Set.of("billing:stats", "billing:search"), roles);
        assertTrue(strings(claims.path("aud")).contains("prod"), claims.path("aud").toString());
        // no quota of product, and no claim for stats (not metered): its role is enough
        assertEquals(Set.of("prod.billing.search"), claimNames(claims, "prod.billing"));
        // accounting and sales both carry the pool of the org for search: Keycloak keeps it once
        JsonNode quotas = claims.at("/prod.billing.search/quotas");
        assertEquals(1, quotas.size(), quotas.toString());
        assertEquals("/", quotas.get(0).path("pool").asText());
        assertEquals(200, quotas.get(0).path("quota").asInt());
        assertTrue(quotas.get(0).path("limit").isMissingNode(), "a hard pool has no limit key: " + quotas);
        assertEquals("daily", quotas.get(0).path("cycle").asText());
    }

    // a quota of team for search in both teams of Emma: the token lists both pools of team next to the pool of the org,
    // the API chooses how to count them
    @Test
    void severalQuotasOfTeamForAMeteredFeature() throws Exception {
        setUpBilling();
        teamService.grantProduct(testRealm.name(), ORG, "sales", "prod", BILLING, new GrantProductRequest(
                List.of("stats", "search"), null, null, Map.of("search", new TeamFeatureQuota(50L, null))));
        teamService.grantProduct(testRealm.name(), ORG, "accounting", "prod", BILLING, new GrantProductRequest(
                null, null, null, Map.of("search", new TeamFeatureQuota(80L, null))));

        JsonNode quotas = logIn("emma", "openid prod").at("/prod.billing.search/quotas");

        assertEquals(3, quotas.size(), quotas.toString());
        Map<String, Integer> limits = new HashMap<>();
        quotas.forEach(quota -> {
            assertEquals("daily", quota.path("cycle").asText());
            limits.put(quota.path("pool").asText(), quota.path("quota").asInt());
        });
        assertEquals(Map.of("/", 200, "/accounting", 80, "/sales", 50), limits);
    }

    // the reference test of the format of the rule: a soft pool says "limit":"soft", a hard one says nothing. One
    // feature soft and one hard, each in its own claim. Emma is in two teams giving search: the soft pool of the org
    // is there once (deduplicated), next to the pool of her team, which has no rule
    @Test
    void aSoftPoolIsMarkedAndAHardOneIsNot() throws Exception {
        setUpBilling();
        teamService.grantProduct(testRealm.name(), ORG, "sales", "prod", BILLING, new GrantProductRequest(
                List.of("stats", "search"), null, null, Map.of("search", new TeamFeatureQuota(50L, null))));
        productService.assign(testRealm.name(), ORG, "prod", BILLING, AssignProductRequest.metered(List.of("stats", "search", "dig"),
                Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY, QuotaLimit.SOFT),
                        "dig", new FeatureQuota(100L, QuotaCycle.MONTHLY, QuotaLimit.HARD))));

        JsonNode claims = logIn("emma", "openid prod");

        JsonNode search = claims.at("/prod.billing.search/quotas");
        assertEquals(2, search.size(), search.toString());
        Set<JsonNode> pools = new HashSet<>();
        search.forEach(pools::add);
        assertEquals(Set.of(new ObjectMapper().readTree("{\"pool\":\"/\",\"quota\":200,\"limit\":\"soft\",\"cycle\":\"daily\"}"),
                new ObjectMapper().readTree("{\"pool\":\"/sales\",\"quota\":50,\"cycle\":\"daily\"}")), pools);
        assertEquals(new ObjectMapper().readTree("[{\"pool\":\"/\",\"quota\":100,\"cycle\":\"monthly\"}]"),
                claims.at("/prod.billing.dig/quotas"));
        assertTrue(claims.at("/prod.billing.dig/quotas/0/limit").isMissingNode(), claims.toString());
    }

    // a renegotiation hard -> soft reaches the next token of the members, with no other call
    @Test
    void aRenegotiationToSoftReachesTheNextToken() throws Exception {
        setUpBilling();
        assertTrue(logIn("emma", "openid prod").at("/prod.billing.search/quotas/0/limit").isMissingNode());

        productService.assign(testRealm.name(), ORG, "prod", BILLING, AssignProductRequest.metered(List.of("stats", "search"),
                Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY, QuotaLimit.SOFT))));

        assertEquals("soft", logIn("emma", "openid prod").at("/prod.billing.search/quotas/0/limit").asText());
    }

    // a simple product: the pool of the org is soft in the token
    @Test
    void aSoftSimpleProduct() throws Exception {
        setUpBilling();
        productService.create(testRealm.name(), "prod", new CreateProductRequest("shop", "Shop", null));
        productService.assign(testRealm.name(), ORG, "prod", "shop",
                new AssignProductRequest(1000L, QuotaCycle.MONTHLY, QuotaLimit.SOFT, List.of(), Map.of(), Map.of()));
        teamService.grantProduct(testRealm.name(), ORG, "readers", "prod", "shop", GrantProductRequest.allFeatures());

        JsonNode claims = logIn("stan", "openid prod");

        assertEquals(new ObjectMapper().readTree("[{\"pool\":\"/\",\"quota\":1000,\"limit\":\"soft\",\"cycle\":\"monthly\"}]"),
                claims.at("/prod.shop/quotas"));
    }

    // only a feature without quota: the role, and no entry for the product in the claim of the catalog
    @Test
    void onlyAFeatureWithoutQuota() throws Exception {
        setUpBilling();

        JsonNode claims = logIn("stan", "openid prod");

        assertEquals(Set.of("billing:stats"), strings(claims.at("/resource_access/prod/roles")));
        assertTrue(claims.path("prod.billing").isMissingNode(), claims.toString());
        assertTrue(CatalogClaims.of(claims, "prod.billing").isEmpty(), claims.toString());
    }

    // a metered feature bought later reaches the token, with its pool, through a team giving every feature bought
    @Test
    void aMeteredFeatureBoughtLaterReachesTheToken() throws Exception {
        setUpBilling();

        productService.assign(testRealm.name(), ORG, "prod", BILLING, AssignProductRequest.metered(List.of("stats", "search", "dig"),
                Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY), "dig", new FeatureQuota(100L, QuotaCycle.MONTHLY))));

        JsonNode claims = logIn("emma", "openid prod");
        assertTrue(strings(claims.at("/resource_access/prod/roles")).contains("billing:dig"), claims.toString());
        assertEquals(Set.of("prod.billing.search", "prod.billing.dig"), claimNames(claims, "prod.billing"));
        assertEquals(100, claims.at("/prod.billing.dig/quotas/0/quota").asInt(), claims.toString());
        // a team that listed its features does not get it: readers gives stats only
        assertFalse(strings(logIn("stan", "openid prod").at("/resource_access/prod/roles")).contains("billing:dig"));
    }

    // a new version of a product (here metered, replacing the simple one): the teams giving the old one give it too,
    // so a member has both during the transition and only the new one once the old one is unassigned
    @Test
    void aNewVersionOfAProductIsCarriedOverToTheTeams() throws Exception {
        String realm = testRealm.name();
        productService.create(realm, "prod", new CreateProductRequest(PRODUCT + "-v2", "Shop repository v2", null,
                List.of(new Feature("search", null, true), new Feature("dig", null)), List.of(), PRODUCT));
        productService.assign(realm, ORG, "prod", PRODUCT + "-v2", AssignProductRequest.metered(List.of("search"),
                Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY))));

        JsonNode claims = logIn("paul", "openid prod");
        assertEquals(Set.of(PRODUCT, PRODUCT + ":search", PRODUCT + "-v2:search", "searcher"),
                strings(claims.at("/resource_access/prod/roles")));
        assertFalse(claims.at("/prod.shop-repository-v2.search/quotas").isMissingNode(), claims.toString());
        assertFalse(claims.at("/prod.shop-repository/quotas").isMissingNode(), claims.toString());

        productService.unassign(realm, ORG, "prod", PRODUCT);

        claims = logIn("paul", "openid prod");
        assertEquals(Set.of(PRODUCT + "-v2:search", "searcher"), strings(claims.at("/resource_access/prod/roles")));
        assertFalse(claims.at("/prod.shop-repository-v2.search/quotas").isMissingNode(), claims.toString());
        assertTrue(claims.at("/prod.shop-repository/quotas").isMissingNode(), claims.toString());
    }

    private void setUpBilling() {
        String realm = testRealm.name();
        productService.create(realm, "prod", new CreateProductRequest(BILLING, "Billing", null, List.of(
                new Feature("read", null), new Feature("stats", null),
                new Feature("search", null, true), new Feature("dig", null, true)), List.of()));
        productService.assign(realm, ORG, "prod", BILLING, AssignProductRequest.metered(List.of("stats", "search"),
                Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY))));

        String emmaId = member("emma");
        String stanId = member("stan");
        for (String team : List.of("accounting", "sales", "readers")) {
            userGroupService.create(realm, ORG, new CreateUserGroupRequest(team));
        }
        teamService.grantProduct(realm, ORG, "accounting", "prod", BILLING, GrantProductRequest.allFeatures());
        teamService.grantProduct(realm, ORG, "sales", "prod", BILLING, new GrantProductRequest(List.of("stats", "search"), null, null));
        teamService.grantProduct(realm, ORG, "readers", "prod", BILLING, new GrantProductRequest(List.of("stats"), null, null));
        userGroupService.addMember(realm, ORG, "accounting", emmaId);
        userGroupService.addMember(realm, ORG, "sales", emmaId);
        userGroupService.addMember(realm, ORG, "readers", stanId);
    }

    private void assign(List<String> boughtFeatures) {
        productService.assign(testRealm.name(), ORG, "prod", PRODUCT,
                new AssignProductRequest(1000L, QuotaCycle.MONTHLY, boughtFeatures, Map.of()));
    }

    /** The login client of the realm (clientId = realm name) accepts the password grant for the test. */
    private void enablePasswordGrant() {
        var clients = testRealm.resource().clients();
        String uuid = clients.findByClientId(testRealm.name()).get(0).getId();
        ClientRepresentation client = clients.get(uuid).toRepresentation();
        client.setDirectAccessGrantsEnabled(true);
        clients.get(uuid).update(client);
    }

    /**
     * A member of acme who can log in by password grant right away (complete profile, no required action): created
     * first with a password, then added to the org, which reuses the user.
     */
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
        return memberService.add(testRealm.name(), ORG, new AddMemberRequest(user.getEmail(), user.getFirstName(), user.getLastName())).id();
    }

    private JsonNode logIn(String username, String scope) throws Exception {
        String form = Map.of(
                        "grant_type", "password",
                        "client_id", testRealm.name(),
                        "username", username,
                        "password", PASSWORD,
                        "scope", scope)
                .entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create(keycloakUrl + "/realms/" + testRealm.name() + "/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<String> response;
        try (HttpClient http = HttpClient.newHttpClient()) {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        }
        assertEquals(200, response.statusCode(), response.body());
        String token = new ObjectMapper().readTree(response.body()).path("access_token").asText();
        // header.payload.signature: the payload is base64url encoded JSON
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

    private static Set<String> pools(JsonNode quotas) {
        return quotas.findValues("pool").stream().map(JsonNode::asText).collect(Collectors.toSet());
    }

    /** The names of the top-level claims under a prefix: for a product, those of its metered features. */
    private static Set<String> claimNames(JsonNode claims, String prefix) {
        Set<String> names = new HashSet<>();
        CatalogClaims.of(claims, prefix).fieldNames().forEachRemaining(names::add);
        return names;
    }
}
