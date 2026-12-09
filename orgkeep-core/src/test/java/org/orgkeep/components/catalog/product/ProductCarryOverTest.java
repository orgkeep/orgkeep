package org.orgkeep.components.catalog.product;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.mockito.InjectSpy;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.mockito.Mockito;
import org.orgkeep.api.CatalogRoleService;
import org.orgkeep.api.CatalogService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.ProductService;
import org.orgkeep.api.TeamService;
import org.orgkeep.api.UserGroupService;
import org.orgkeep.api.exceptions.InvalidRequestException;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.model.AssignProductRequest;
import org.orgkeep.api.model.CreateCatalogRequest;
import org.orgkeep.api.model.CreateCatalogRoleRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateProductRequest;
import org.orgkeep.api.model.CreateUserGroupRequest;
import org.orgkeep.api.model.Feature;
import org.orgkeep.api.model.FeatureQuota;
import org.orgkeep.api.model.GrantProductRequest;
import org.orgkeep.api.model.OrgGroups;
import org.orgkeep.api.model.Product;
import org.orgkeep.api.model.QuotaCycle;
import org.orgkeep.api.model.TeamFeatureQuota;
import org.orgkeep.api.model.UpdateProductRequest;
import org.orgkeep.components.organisation.usergroup.team.TeamAlignment;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.repository.keycloak.KeycloakGroups;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * A product that replaces another (a "v2"): {@code replaces} at creation, and the carry-over of the teams of an org
 * when the new product is first assigned to it. Real services against the Keycloak of Dev Services, in one realm for
 * the whole class. The assertions read the groups of the teams in Keycloak: what is written on them is what the native
 * mappers put in the tokens (the tokens are checked by TeamTokenTest).
 * <p>
 * Fixture (@BeforeEach): the catalog "prod", the org "acme" with three teams "ops", "sales" and "devs".
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProductCarryOverTest {
    private static final String CATALOG = "prod";
    private static final String ORG = "acme";
    private static final FeatureQuota DAILY_200 = new FeatureQuota(200L, QuotaCycle.DAILY);

    @Inject OrgService orgService;
    @Inject CatalogService catalogService;
    @Inject CatalogRoleService catalogRoleService;
    @Inject ProductService productService;
    @Inject TeamService teamService;
    @Inject UserGroupService userGroupService;
    @InjectSpy TeamAlignment teamAlignment;
    @InjectSpy KeycloakGroups groups;

    private TestRealm testRealm;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
    }

    @BeforeEach
    void setUpFixture() {
        catalogService.create(realm(), new CreateCatalogRequest(CATALOG, "Production", null));
        orgService.create(realm(), new CreateOrgRequest(ORG, Set.of(), null, null));
        for (String team : List.of("ops", "sales", "devs")) {
            userGroupService.create(realm(), ORG, new CreateUserGroupRequest(team));
        }
    }

    @AfterEach
    void cleanUp() {
        for (String org : List.of(ORG, "beta")) {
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
            for (var role : catalogRoleService.list(realm(), catalog.name())) {
                catalogRoleService.delete(realm(), catalog.name(), role.name());
            }
            catalogService.delete(realm(), catalog.name());
        }
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    // ---- replaces

    @Test
    void createStoresReplacesAndGetAndListReturnIt() {
        productService.create(realm(), CATALOG, new CreateProductRequest("billing", "Billing", null));

        Product v2 = productService.create(realm(), CATALOG, create("billing-v2", "billing", new Feature("read", null)));

        assertEquals("billing", v2.replaces());
        RoleRepresentation role = resource().clients().get(catalogUuid()).roles().get("billing-v2").toRepresentation();
        assertEquals(List.of("billing"), role.getAttributes().get("replaces"));
        assertEquals("billing", productService.get(realm(), CATALOG, "billing-v2").replaces());
        assertEquals(Map.of("billing", "null", "billing-v2", "billing"), productService.list(realm(), CATALOG).stream()
                .collect(Collectors.toMap(Product::name, product -> String.valueOf(product.replaces()))));
    }

    @Test
    void createRefusesWhatIsNotAProductOfTheCatalog() {
        productService.create(realm(), CATALOG, new CreateProductRequest("billing", "Billing", null,
                List.of(new Feature("read", null)), List.of()));
        catalogRoleService.create(realm(), CATALOG, new CreateCatalogRoleRequest("searcher", null, null, true));
        catalogService.create(realm(), new CreateCatalogRequest("sandbox", "Sandbox", null));
        productService.create(realm(), "sandbox", new CreateProductRequest("elsewhere", "Elsewhere", null));

        for (String replaces : List.of("unknown", "searcher", "billing:read", "elsewhere")) {
            assertThrowsExactly(InvalidRequestException.class, () ->
                    productService.create(realm(), CATALOG, create("billing-v2", replaces)), replaces);
        }
        // nothing created
        assertEquals(List.of("billing"), productService.list(realm(), CATALOG).stream().map(Product::name).toList());
    }

    @Test
    void updateKeepsReplaces() {
        productService.create(realm(), CATALOG, new CreateProductRequest("billing", "Billing", null));
        productService.create(realm(), CATALOG, create("billing-v2", "billing"));

        Product updated = productService.update(realm(), CATALOG, "billing-v2", new UpdateProductRequest("Billing 2", "New", List.of()));

        assertEquals("billing", updated.replaces());
        assertEquals("Billing 2", updated.displayName());
    }

    // ---- carry-over

    // the example of the spec: a simple product to a metered one
    @Test
    void simpleToMeteredCarriesTheFeaturesAndSkipsTheTeamsWithNothingLeft() {
        productService.create(realm(), CATALOG, new CreateProductRequest("billing", "Billing", null,
                List.of(new Feature("read", null), new Feature("export", null)), List.of()));
        productService.assign(realm(), ORG, CATALOG, "billing",
                new AssignProductRequest(1000L, QuotaCycle.MONTHLY, List.of("read", "export"), Map.of()));
        teamService.grantProduct(realm(), ORG, "ops", CATALOG, "billing", new GrantProductRequest(null, 100L, QuotaCycle.MONTHLY));
        teamService.grantProduct(realm(), ORG, "sales", CATALOG, "billing", new GrantProductRequest(List.of("export"), null, null));
        teamService.grantProduct(realm(), ORG, "devs", CATALOG, "billing", new GrantProductRequest(List.of(), null, null));
        Map<String, Map<String, List<String>>> before = Map.of("ops", attributesWithout("ops", "billing-v2"),
                "sales", attributesWithout("sales", "billing-v2"), "devs", attributesWithout("devs", "billing-v2"));
        Map<String, Set<String>> rolesBefore = Map.of("ops", roles("ops"), "sales", roles("sales"), "devs", roles("devs"));
        productService.create(realm(), CATALOG, create("billing-v2", "billing",
                new Feature("read", null), new Feature("export", null), new Feature("search", null, true)));

        productService.assign(realm(), ORG, CATALOG, "billing-v2",
                AssignProductRequest.metered(List.of("read", "search"), Map.of("search", DAILY_200)));

        Map<String, List<String>> ops = attributes("ops");
        assertEquals(List.of("all"), ops.get("grant:prod:billing-v2"));
        // across kinds: the quota of team does not follow
        assertFalse(ops.containsKey("grant:prod:billing-v2:quota"));
        assertEquals(Set.of("billing", "billing:read", "billing:export", "billing-v2:read", "billing-v2:search"), roles("ops"));
        assertEquals(List.of("{\"pool\":\"/\",\"quota\":200,\"cycle\":\"daily\"}"), ops.get("prod.billing-v2.search.quotas"));
        // export was not bought for the v2 and the v2 is metered: nothing left to give, skipped
        assertFalse(attributes("sales").containsKey("grant:prod:billing-v2"));
        assertFalse(attributes("devs").containsKey("grant:prod:billing-v2"));
        // the old product is untouched on the three teams
        for (String team : List.of("ops", "sales", "devs")) {
            assertEquals(before.get(team), attributesWithout(team, "billing-v2"), team);
            assertEquals(rolesBefore.get(team), roles(team).stream().filter(role -> !role.startsWith("billing-v2")).collect(Collectors.toSet()), team);
        }
    }

    @Test
    void simpleToSimpleCopiesTheTeamQuotaAndItsCycle() {
        productService.create(realm(), CATALOG, new CreateProductRequest("shop", "Shop", null,
                List.of(new Feature("read", null)), List.of()));
        productService.assign(realm(), ORG, CATALOG, "shop", new AssignProductRequest(1000L, QuotaCycle.MONTHLY, List.of("read"), Map.of()));
        teamService.grantProduct(realm(), ORG, "ops", CATALOG, "shop", new GrantProductRequest(null, 100L, QuotaCycle.DAILY));
        productService.create(realm(), CATALOG, create("shop-v2", "shop", new Feature("read", null)));

        productService.assign(realm(), ORG, CATALOG, "shop-v2", new AssignProductRequest(500L, QuotaCycle.YEARLY, List.of("read"), Map.of()));

        Map<String, List<String>> ops = attributes("ops");
        assertEquals(List.of("100"), ops.get("grant:prod:shop-v2:quota"));
        assertEquals(List.of("daily"), ops.get("grant:prod:shop-v2:quota-cycle"));
        assertEquals(Set.of("{\"pool\":\"/\",\"quota\":500,\"cycle\":\"yearly\"}", "{\"pool\":\"/ops\",\"quota\":100,\"cycle\":\"daily\"}"),
                Set.copyOf(ops.get("prod.shop-v2.quotas")));
        assertEquals(Set.of("shop", "shop:read", "shop-v2", "shop-v2:read"), roles("ops"));
    }

    @Test
    void meteredToMeteredCopiesAFeatureQuotaAndDropsAnother() {
        productService.create(realm(), CATALOG, new CreateProductRequest("billing", "Billing", null,
                List.of(new Feature("search", null, true), new Feature("dig", null, true)), List.of()));
        productService.assign(realm(), ORG, CATALOG, "billing", AssignProductRequest.metered(List.of("search", "dig"),
                Map.of("search", DAILY_200, "dig", new FeatureQuota(100L, QuotaCycle.DAILY))));
        teamService.grantProduct(realm(), ORG, "ops", CATALOG, "billing", new GrantProductRequest(null, null, null,
                Map.of("search", new TeamFeatureQuota(50L, QuotaCycle.MONTHLY), "dig", new TeamFeatureQuota(5L, QuotaCycle.MONTHLY))));
        productService.create(realm(), CATALOG, create("billing-v2", "billing",
                new Feature("search", null, true), new Feature("dig", null, true)));

        // dig is not bought for the v2
        productService.assign(realm(), ORG, CATALOG, "billing-v2", AssignProductRequest.metered(List.of("search"), Map.of("search", DAILY_200)));

        Map<String, List<String>> ops = attributes("ops");
        assertEquals(List.of("50"), ops.get("grant:prod:billing-v2:quota:search"));
        assertEquals(List.of("monthly"), ops.get("grant:prod:billing-v2:quota-cycle:search"));
        assertFalse(ops.containsKey("grant:prod:billing-v2:quota:dig"));
        assertEquals(Set.of("{\"pool\":\"/\",\"quota\":200,\"cycle\":\"daily\"}", "{\"pool\":\"/ops\",\"quota\":50,\"cycle\":\"monthly\"}"),
                Set.copyOf(ops.get("prod.billing-v2.search.quotas")));
    }

    @Test
    void otherOrgsAreUntouched() {
        orgService.create(realm(), new CreateOrgRequest("beta", Set.of(), null, null));
        userGroupService.create(realm(), "beta", new CreateUserGroupRequest("ops"));
        productService.create(realm(), CATALOG, new CreateProductRequest("billing", "Billing", null));
        for (String org : List.of(ORG, "beta")) {
            productService.assign(realm(), org, CATALOG, "billing", new AssignProductRequest(1000L, QuotaCycle.MONTHLY));
            teamService.grantProduct(realm(), org, "ops", CATALOG, "billing", GrantProductRequest.allFeatures());
        }
        productService.create(realm(), CATALOG, create("billing-v2", "billing"));

        productService.assign(realm(), ORG, CATALOG, "billing-v2", new AssignProductRequest(1000L, QuotaCycle.MONTHLY));

        assertTrue(attributes("ops").containsKey("grant:prod:billing-v2"));
        GroupRepresentation beta = resource().getGroupByPath("/beta/user-groups/ops");
        assertFalse(beta.getAttributes().containsKey("grant:prod:billing-v2"));
    }

    @Test
    void noCopyWithoutReplacesNorWithoutTheReplacedProductInTheOrg() {
        productService.create(realm(), CATALOG, new CreateProductRequest("billing", "Billing", null));
        productService.assign(realm(), ORG, CATALOG, "billing", new AssignProductRequest(1000L, QuotaCycle.MONTHLY));
        teamService.grantProduct(realm(), ORG, "ops", CATALOG, "billing", GrantProductRequest.allFeatures());
        // not replacing anything
        productService.create(realm(), CATALOG, new CreateProductRequest("other", "Other", null));
        productService.assign(realm(), ORG, CATALOG, "other", new AssignProductRequest(1000L, QuotaCycle.MONTHLY));
        // replaces a product that "beta" has, but this org does not
        productService.create(realm(), CATALOG, new CreateProductRequest("shop", "Shop", null));
        productService.create(realm(), CATALOG, create("shop-v2", "shop"));

        productService.assign(realm(), ORG, CATALOG, "shop-v2", new AssignProductRequest(1000L, QuotaCycle.MONTHLY));

        assertFalse(attributes("ops").containsKey("grant:prod:other"));
        assertFalse(attributes("ops").containsKey("grant:prod:shop-v2"));
    }

    // a renegotiation never copies: the org admins may have changed their teams since
    @Test
    void renegotiationDoesNotCopyAgain() {
        productService.create(realm(), CATALOG, new CreateProductRequest("billing", "Billing", null));
        productService.assign(realm(), ORG, CATALOG, "billing", new AssignProductRequest(1000L, QuotaCycle.MONTHLY));
        teamService.grantProduct(realm(), ORG, "ops", CATALOG, "billing", GrantProductRequest.allFeatures());
        productService.create(realm(), CATALOG, create("billing-v2", "billing"));
        productService.assign(realm(), ORG, CATALOG, "billing-v2", new AssignProductRequest(1000L, QuotaCycle.MONTHLY));
        assertTrue(attributes("ops").containsKey("grant:prod:billing-v2"));
        teamService.revokeProduct(realm(), ORG, "ops", CATALOG, "billing-v2");

        productService.assign(realm(), ORG, CATALOG, "billing-v2", new AssignProductRequest(2000L, QuotaCycle.DAILY));

        assertFalse(attributes("ops").containsKey("grant:prod:billing-v2"));
    }

    @Test
    void unassigningTheOldProductLeavesTheNewGrants() {
        productService.create(realm(), CATALOG, new CreateProductRequest("billing", "Billing", null));
        productService.assign(realm(), ORG, CATALOG, "billing", new AssignProductRequest(1000L, QuotaCycle.MONTHLY));
        teamService.grantProduct(realm(), ORG, "ops", CATALOG, "billing", GrantProductRequest.allFeatures());
        productService.create(realm(), CATALOG, create("billing-v2", "billing"));
        productService.assign(realm(), ORG, CATALOG, "billing-v2", new AssignProductRequest(1000L, QuotaCycle.MONTHLY));

        productService.unassign(realm(), ORG, CATALOG, "billing");

        Map<String, List<String>> ops = attributes("ops");
        assertFalse(ops.containsKey("grant:prod:billing"));
        assertEquals(List.of("all"), ops.get("grant:prod:billing-v2"));
        assertEquals(Set.of("billing-v2"), roles("ops"));
    }

    // a failure during the copy: neither the group nor the choices stay, and the same call repeated copies
    @Test
    void aFailureDuringTheCopyRollsTheAssignmentBack() {
        productService.create(realm(), CATALOG, new CreateProductRequest("billing", "Billing", null));
        productService.assign(realm(), ORG, CATALOG, "billing", new AssignProductRequest(1000L, QuotaCycle.MONTHLY));
        teamService.grantProduct(realm(), ORG, "ops", CATALOG, "billing", GrantProductRequest.allFeatures());
        productService.create(realm(), CATALOG, create("billing-v2", "billing"));
        Mockito.doThrow(new IllegalStateException("Keycloak unavailable"))
                .doCallRealMethod()
                .when(teamAlignment).align(anyString(), anyString(), anyString(), anyString());

        assertThrows(IllegalStateException.class, () -> productService.assign(realm(), ORG, CATALOG, "billing-v2",
                new AssignProductRequest(1000L, QuotaCycle.MONTHLY)));

        assertTrue(groups.find(realm(), OrgGroups.assignment(ORG, CATALOG, "billing-v2")).isEmpty());
        assertNull(attributesOrNull("ops", "grant:prod:billing-v2"));
        assertEquals(Set.of("billing"), roles("ops"));

        productService.assign(realm(), ORG, CATALOG, "billing-v2", new AssignProductRequest(1000L, QuotaCycle.MONTHLY));

        assertEquals(List.of("all"), attributes("ops").get("grant:prod:billing-v2"));
        assertEquals(Set.of("billing", "billing-v2"), roles("ops"));
    }

    // the rollback fails too: the original failure is the one thrown, the other one is attached to it
    @Test
    void aFailingRollbackKeepsTheOriginalFailure() {
        productService.create(realm(), CATALOG, new CreateProductRequest("billing", "Billing", null));
        productService.assign(realm(), ORG, CATALOG, "billing", new AssignProductRequest(1000L, QuotaCycle.MONTHLY));
        teamService.grantProduct(realm(), ORG, "ops", CATALOG, "billing", GrantProductRequest.allFeatures());
        productService.create(realm(), CATALOG, create("billing-v2", "billing"));
        Mockito.doThrow(new IllegalStateException("Keycloak unavailable"))
                .when(teamAlignment).align(anyString(), anyString(), anyString(), anyString());
        Mockito.doThrow(new IllegalArgumentException("rollback failed"))
                .doCallRealMethod()
                .when(teamAlignment).revoke(anyString(), anyString(), anyString(), anyString());

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> productService.assign(realm(),
                ORG, CATALOG, "billing-v2", new AssignProductRequest(1000L, QuotaCycle.MONTHLY)));

        assertEquals("Keycloak unavailable", thrown.getMessage());
        assertEquals(1, thrown.getSuppressed().length);
        assertEquals("rollback failed", thrown.getSuppressed()[0].getMessage());
    }

    // ---- helpers

    private CreateProductRequest create(String name, String replaces, Feature... features) {
        return new CreateProductRequest(name, name, null, List.of(features), List.of(), replaces);
    }

    private List<String> attributesOrNull(String team, String name) {
        return attributes(team).get(name);
    }

    private Map<String, List<String>> attributes(String team) {
        GroupRepresentation group = resource().getGroupByPath("/" + ORG + "/user-groups/" + team);
        return group.getAttributes() == null ? Map.of() : group.getAttributes();
    }

    /** The attributes of a team, without what is about the given product (to compare the others). */
    private Map<String, List<String>> attributesWithout(String team, String product) {
        return attributes(team).entrySet().stream()
                .filter(entry -> !entry.getKey().contains(product))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private Set<String> roles(String team) {
        GroupRepresentation group = resource().getGroupByPath("/" + ORG + "/user-groups/" + team);
        return resource().groups().group(group.getId()).roles().clientLevel(catalogUuid()).listAll().stream()
                .map(RoleRepresentation::getName)
                .collect(Collectors.toSet());
    }

    private String catalogUuid() {
        return resource().clients().findByClientId(CATALOG).get(0).getId();
    }

    private org.keycloak.admin.client.resource.RealmResource resource() {
        return testRealm.resource();
    }

    private String realm() {
        return testRealm.name();
    }
}
