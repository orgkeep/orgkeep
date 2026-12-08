package org.orgkeep.components.organisation.usergroup.team;

import org.orgkeep.api.CatalogRoleService;
import org.orgkeep.api.CatalogService;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.ProductService;
import org.orgkeep.api.TeamService;
import org.orgkeep.api.UserGroupService;
import org.orgkeep.api.exceptions.CatalogNotAssignedException;
import org.orgkeep.api.exceptions.InvalidRequestException;
import org.orgkeep.api.exceptions.OperationNotAllowedException;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.exceptions.ProductNotAssignedException;
import org.orgkeep.api.exceptions.UserGroupNotFoundException;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.AssignProductRequest;
import org.orgkeep.api.model.AvailableFeature;
import org.orgkeep.api.model.AvailableProduct;
import org.orgkeep.api.model.CatalogRole;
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
import org.orgkeep.api.model.TeamCatalogRole;
import org.orgkeep.api.model.TeamFeatureQuota;
import org.orgkeep.api.model.TeamProduct;
import org.orgkeep.api.model.UpdateCatalogRoleRequest;
import org.orgkeep.api.model.UpdateProductRequest;
import org.orgkeep.api.model.UserGroup;
import org.orgkeep.fixtures.TestRealm;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;

/**
 * What the teams give, against the Keycloak of Dev Services, in one realm for the whole class. The assertions read
 * Keycloak directly: the role mappings and attributes of the group of the team are what the native mappers put in
 * the tokens (the tokens themselves are checked by TeamTokenTest).
 * <p>
 * Common setup: the catalog "prod" with the product "shop-repository" (features search and dig, an enum parameter
 * region), assigned to the org "acme" with a quota of 1000 a month, the org bought "search" only. The team "ops" has
 * one member, alice. The tests of a metered product add "billing" first (see assignBilling).
 * <p>
 * One realm for the whole class (@BeforeAll); the fixture is rebuilt before every test (@BeforeEach) and torn
 * down after it (@AfterEach).
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TeamServiceTest {
    private static final String CATALOG = "prod";
    private static final String PRODUCT = "shop-repository";
    private static final String ORG = "acme";
    private static final String TEAM = "ops";
    private static final String QUOTAS = "prod.shop-repository.quotas";
    private static final String PARAMS = "prod.shop-repository.params";
    private static final String ORG_POOL = "{\"pool\":\"/\",\"quota\":1000,\"cycle\":\"monthly\"}";
    private static final ParamDefinition REGION = new ParamDefinition("region", ParamType.ENUM, true, "eu", List.of("eu", "us"));
    private static final String BILLING = "billing";
    // a metered product: one attribute per metered feature, read by the mapper of the feature
    private static final String SEARCH_QUOTAS = "prod.billing.search.quotas";
    private static final String DIG_QUOTAS = "prod.billing.dig.quotas";
    private static final String SEARCH_POOL = "{\"pool\":\"/\",\"quota\":200,\"cycle\":\"daily\"}";
    private static final String DIG_POOL = "{\"pool\":\"/\",\"quota\":100,\"cycle\":\"daily\"}";
    private static final String SEARCH_TEAM_POOL = "{\"pool\":\"/ops\",\"quota\":50,\"cycle\":\"daily\"}";

    @Inject TeamService teamService;
    @Inject UserGroupService userGroupService;
    @Inject ProductService productService;
    @Inject CatalogService catalogService;
    @Inject CatalogRoleService catalogRoleService;
    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;

    private TestRealm testRealm;
    private String aliceId;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
    }

    @BeforeEach
    void setUpFixture() {
        catalogService.create(realmName(), new CreateCatalogRequest(CATALOG, "Production", null));
        productService.create(realmName(), CATALOG, new CreateProductRequest(PRODUCT, "Shop repository", null,
                List.of(new Feature("search", "Search engine"), new Feature("dig", null)), List.of(REGION)));
        orgService.create(realmName(), new CreateOrgRequest(ORG, Set.of(), null, null));
        assign(List.of("search"));
        userGroupService.create(realmName(), ORG, new CreateUserGroupRequest(TEAM));
        aliceId = addMember("alice@acme.test");
        userGroupService.addMember(realmName(), ORG, TEAM, aliceId);
    }

    @AfterEach
    void cleanUp() {
        try {
            orgService.delete(realmName(), ORG);
        } catch (OrgNotFoundException ignored) {
            // not created by this test
        }
        for (var catalog : catalogService.list(realmName())) {
            for (var product : productService.list(realmName(), catalog.name())) {
                productService.delete(realmName(), catalog.name(), product.name());
            }
            for (var role : catalogRoleService.list(realmName(), catalog.name())) {
                catalogRoleService.delete(realmName(), catalog.name(), role.name());
            }
            catalogService.delete(realmName(), catalog.name());
        }
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    // no feature listed: the team gives the product with every feature the org bought, the pool of the org, its parameters
    @Test
    void grantWithoutFeaturesGivesEveryBoughtFeature() {
        TeamProduct given = teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, PRODUCT, GrantProductRequest.allFeatures());

        assertEquals(new TeamProduct(CATALOG, PRODUCT, null, List.of("search"), null, null, Map.of()), given);
        assertEquals(Set.of(PRODUCT, PRODUCT + ":search"), teamRoles(TEAM));
        Map<String, List<String>> attributes = team(TEAM).getAttributes();
        assertEquals(List.of(ORG_POOL), attributes.get(QUOTAS));
        assertEquals(List.of("{\"region\":\"eu\"}"), attributes.get(PARAMS));
        assertEquals(List.of("all"), attributes.get("grant:prod:shop-repository"));
    }

    // "every feature bought" follows the purchases: a feature bought later reaches the team without the org admin
    @Test
    void everyBoughtFeatureFollowsThePurchases() {
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, PRODUCT, GrantProductRequest.allFeatures());

        assign(List.of("search", "dig"));

        assertEquals(Set.of(PRODUCT, PRODUCT + ":search", PRODUCT + ":dig"), teamRoles(TEAM));
    }

    // a listed feature is given only while the org has bought it, and comes back when the org buys it again
    @Test
    void listedFeaturesAreCappedByThePurchases() {
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, PRODUCT, new GrantProductRequest(List.of("search"), null, null));
        assertEquals(Set.of(PRODUCT, PRODUCT + ":search"), teamRoles(TEAM));

        assign(List.of("dig"));
        assertEquals(Set.of(PRODUCT), teamRoles(TEAM));

        assign(List.of("search", "dig"));
        // dig is bought but not asked for by the team
        assertEquals(Set.of(PRODUCT, PRODUCT + ":search"), teamRoles(TEAM));
    }

    // an empty list: the product without any feature (the catalog roles of the user decide what they can do)
    @Test
    void grantWithAnEmptyListGivesTheProductAlone() {
        TeamProduct given = teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, PRODUCT,
                new GrantProductRequest(List.of(), null, null));

        assertEquals(List.of(), given.features());
        assertEquals(Set.of(PRODUCT), teamRoles(TEAM));
    }

    @Test
    void grantRefusesWhatTheOrgDoesNotHave() {
        // never more than the org bought
        assertThrowsExactly(InvalidRequestException.class, () -> teamService.grantProduct(realmName(), ORG, TEAM,
                CATALOG, PRODUCT, new GrantProductRequest(List.of("dig"), null, null)));
        // a cycle alone means nothing
        assertThrowsExactly(InvalidRequestException.class, () -> teamService.grantProduct(realmName(), ORG, TEAM,
                CATALOG, PRODUCT, new GrantProductRequest(null, null, QuotaCycle.DAILY)));
        productService.create(realmName(), CATALOG, new CreateProductRequest("billing", "Billing", null));
        assertThrowsExactly(ProductNotAssignedException.class, () -> teamService.grantProduct(realmName(), ORG, TEAM,
                CATALOG, "billing", GrantProductRequest.allFeatures()));
        assertThrowsExactly(UserGroupNotFoundException.class, () -> teamService.grantProduct(realmName(), ORG, "unknown",
                CATALOG, PRODUCT, GrantProductRequest.allFeatures()));
    }

    // the quota of the team is a second pool, "/<team>" under the root of the org "/"; its cycle defaults to the one
    // of the org
    @Test
    void aQuotaOfTeamAddsItsPool() {
        TeamProduct given = teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, PRODUCT,
                new GrantProductRequest(null, 300L, null));

        assertEquals(QuotaCycle.MONTHLY, given.cycle());
        assertEquals(Set.of(ORG_POOL, "{\"pool\":\"/ops\",\"quota\":300,\"cycle\":\"monthly\"}"),
                Set.copyOf(team(TEAM).getAttributes().get(QUOTAS)));
    }

    // a soft org pool is written with "limit":"soft" on every team that gives the product; the pool of a team never
    // carries a rule; and a renegotiation back to hard drops the key
    @Test
    void aSoftPoolOfTheOrgReachesEveryTeam() {
        userGroupService.create(realmName(), ORG, new CreateUserGroupRequest("analysts"));
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, PRODUCT, new GrantProductRequest(null, 300L, null));
        teamService.grantProduct(realmName(), ORG, "analysts", CATALOG, PRODUCT, GrantProductRequest.allFeatures());

        productService.assign(realmName(), ORG, CATALOG, PRODUCT, new AssignProductRequest(1000L, QuotaCycle.MONTHLY,
                QuotaLimit.SOFT, List.of("search"), Map.of(), Map.of("region", "eu")));

        String softOrgPool = "{\"pool\":\"/\",\"quota\":1000,\"limit\":\"soft\",\"cycle\":\"monthly\"}";
        assertEquals(Set.of(softOrgPool, "{\"pool\":\"/ops\",\"quota\":300,\"cycle\":\"monthly\"}"),
                Set.copyOf(team(TEAM).getAttributes().get(QUOTAS)));
        assertEquals(List.of(softOrgPool), team("analysts").getAttributes().get(QUOTAS));

        productService.assign(realmName(), ORG, CATALOG, PRODUCT, new AssignProductRequest(1000L, QuotaCycle.MONTHLY,
                QuotaLimit.HARD, List.of("search"), Map.of(), Map.of("region", "eu")));

        assertEquals(List.of(ORG_POOL), team("analysts").getAttributes().get(QUOTAS));
    }

    // a metered feature: the rule of the org pool is the one of the feature, the team pool of the feature stays hard
    @Test
    void aSoftPoolOfAMeteredFeatureReachesTheTeam() {
        productService.create(realmName(), CATALOG, new CreateProductRequest(BILLING, "Billing", null,
                List.of(new Feature("search", null, true), new Feature("dig", null, true)), List.of()));
        productService.assign(realmName(), ORG, CATALOG, BILLING, AssignProductRequest.metered(List.of("search", "dig"),
                Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY, QuotaLimit.SOFT),
                        "dig", new FeatureQuota(100L, QuotaCycle.DAILY, QuotaLimit.HARD))));

        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, BILLING, new GrantProductRequest(
                null, null, null, Map.of("search", new TeamFeatureQuota(50L, null))));

        assertEquals(Set.of("{\"pool\":\"/\",\"quota\":200,\"limit\":\"soft\",\"cycle\":\"daily\"}", SEARCH_TEAM_POOL),
                Set.copyOf(team(TEAM).getAttributes().get(SEARCH_QUOTAS)));
        assertEquals(List.of(DIG_POOL), team(TEAM).getAttributes().get(DIG_QUOTAS));
    }

    // a renegotiation reaches the teams: new pool of the org
    @Test
    void aRenegotiationReachesTheTeams() {
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, PRODUCT, GrantProductRequest.allFeatures());

        productService.assign(realmName(), ORG, CATALOG, PRODUCT,
                new AssignProductRequest(50L, QuotaCycle.DAILY, List.of("search"), Map.of("region", "us")));

        Map<String, List<String>> attributes = team(TEAM).getAttributes();
        assertEquals(List.of("{\"pool\":\"/\",\"quota\":50,\"cycle\":\"daily\"}"), attributes.get(QUOTAS));
        assertEquals(List.of("{\"region\":\"us\"}"), attributes.get(PARAMS));
    }

    // a member may be in two teams with a quota for the same product, whichever comes first (the quota or the
    // membership): the token lists both pools of team, the API of the realm owner chooses how to count
    @Test
    void aMemberMayHaveSeveralQuotasOfTeamForAProduct() {
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, PRODUCT, new GrantProductRequest(null, 300L, null));
        userGroupService.create(realmName(), ORG, new CreateUserGroupRequest("analysts"));
        userGroupService.addMember(realmName(), ORG, "analysts", aliceId);
        teamService.grantProduct(realmName(), ORG, "analysts", CATALOG, PRODUCT, new GrantProductRequest(null, 100L, null));
        userGroupService.create(realmName(), ORG, new CreateUserGroupRequest("auditors"));
        teamService.grantProduct(realmName(), ORG, "auditors", CATALOG, PRODUCT, new GrantProductRequest(null, 10L, null));
        userGroupService.addMember(realmName(), ORG, "auditors", aliceId);

        assertEquals(Set.of(ORG_POOL, "{\"pool\":\"/analysts\",\"quota\":100,\"cycle\":\"monthly\"}"),
                Set.copyOf(team("analysts").getAttributes().get(QUOTAS)));
        assertEquals(Set.of(ORG_POOL, "{\"pool\":\"/auditors\",\"quota\":10,\"cycle\":\"monthly\"}"),
                Set.copyOf(team("auditors").getAttributes().get(QUOTAS)));
    }

    @Test
    void revokeTakesEverythingAway() {
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, PRODUCT, new GrantProductRequest(null, 300L, null));

        teamService.revokeProduct(realmName(), ORG, TEAM, CATALOG, PRODUCT);
        // idempotent
        teamService.revokeProduct(realmName(), ORG, TEAM, CATALOG, PRODUCT);

        assertEquals(Set.of(), teamRoles(TEAM));
        assertEquals(Map.of(), teamAttributes(TEAM));
    }

    // unassigned: the teams lose the product, and the catalog roles of a catalog where the org has nothing left
    @Test
    void unassignTakesTheProductAndTheCatalogRolesAway() {
        catalogRoleService.create(realmName(), CATALOG, new CreateCatalogRoleRequest("searcher", null, null, true));
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, PRODUCT, GrantProductRequest.allFeatures());
        teamService.grantCatalogRole(realmName(), ORG, TEAM, CATALOG, "searcher");
        assertEquals(Set.of(PRODUCT, PRODUCT + ":search", "searcher"), teamRoles(TEAM));

        productService.unassign(realmName(), ORG, CATALOG, PRODUCT);

        assertEquals(Set.of(), teamRoles(TEAM));
        assertEquals(Map.of(), teamAttributes(TEAM));
    }

    // a feature deleted by the realm owner: Keycloak takes it from the groups, the team forgets it in its choices
    @Test
    void aDeletedFeatureIsForgotten() {
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, PRODUCT, new GrantProductRequest(List.of("search"), null, null));

        productService.deleteFeature(realmName(), CATALOG, PRODUCT, "search");

        assertEquals(Set.of(PRODUCT), teamRoles(TEAM));
        assertNull(team(TEAM).getAttributes().get("grant:prod:shop-repository:features"));
    }

    // a new parameter of the schema reaches the teams with its default
    @Test
    void aNewParameterReachesTheTeams() {
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, PRODUCT, GrantProductRequest.allFeatures());

        productService.update(realmName(), CATALOG, PRODUCT, new UpdateProductRequest("Shop repository", null,
                List.of(REGION, new ParamDefinition("seats", ParamType.NUMBER, false, "10", List.of()))));

        // typed after the schema: a number is a JSON number
        assertEquals(List.of("{\"region\":\"eu\",\"seats\":10}"), team(TEAM).getAttributes().get(PARAMS));
    }

    // Keycloak stores a group attribute in 255 characters: the parameters of an org must fit in one value
    @Test
    void parametersLongerThanAnAttributeAreRefused() {
        List<ParamDefinition> schema = List.of("a", "b", "c").stream()
                .map(name -> new ParamDefinition(name, ParamType.STRING, false, null, List.of()))
                .toList();
        productService.create(realmName(), CATALOG, new CreateProductRequest("notes", "Notes", null, List.of(), schema));
        String hundred = "x".repeat(100);

        assertThrowsExactly(InvalidRequestException.class, () -> productService.assign(realmName(), ORG, CATALOG, "notes",
                new AssignProductRequest(10L, QuotaCycle.DAILY, List.of(), Map.of("a", hundred, "b", hundred, "c", hundred))));
    }

    @Test
    void catalogRolesOfATeam() {
        catalogRoleService.create(realmName(), CATALOG, new CreateCatalogRoleRequest("stats", null, null, true));
        catalogRoleService.create(realmName(), CATALOG, new CreateCatalogRoleRequest("anonymous", null, null, false));

        teamService.grantCatalogRole(realmName(), ORG, TEAM, CATALOG, "stats");
        // idempotent
        teamService.grantCatalogRole(realmName(), ORG, TEAM, CATALOG, "stats");

        assertEquals(Set.of("stats"), teamRoles(TEAM));
        assertEquals(List.of("stats"), teamService.grantableRoles(realmName(), ORG, CATALOG).stream()
                .map(CatalogRole::name).toList());
        // reserved to the realm owner
        assertThrowsExactly(OperationNotAllowedException.class,
                () -> teamService.grantCatalogRole(realmName(), ORG, TEAM, CATALOG, "anonymous"));

        teamService.revokeCatalogRole(realmName(), ORG, TEAM, CATALOG, "stats");
        assertEquals(Set.of(), teamRoles(TEAM));
    }

    // only in a catalog where the org has a product
    @Test
    void catalogRolesOnlyInACatalogOfTheOrg() {
        catalogService.create(realmName(), new CreateCatalogRequest("sandbox", "Sandbox", null));
        catalogRoleService.create(realmName(), "sandbox", new CreateCatalogRoleRequest("stats", null, null, true));

        assertThrowsExactly(OperationNotAllowedException.class,
                () -> teamService.grantCatalogRole(realmName(), ORG, TEAM, "sandbox", "stats"));
        assertThrowsExactly(CatalogNotAssignedException.class,
                () -> teamService.grantableRoles(realmName(), ORG, "sandbox"));
        assertEquals(List.of(CATALOG), teamService.catalogs(realmName(), ORG));
    }

    // made reserved to the realm owner: the teams lose it, a user holding it directly keeps it
    @Test
    void aRoleNoLongerGrantableLeavesTheTeams() {
        catalogRoleService.create(realmName(), CATALOG, new CreateCatalogRoleRequest("stats", null, null, true));
        teamService.grantCatalogRole(realmName(), ORG, TEAM, CATALOG, "stats");
        catalogRoleService.grant(realmName(), CATALOG, "stats", aliceId);

        catalogRoleService.update(realmName(), CATALOG, "stats", new UpdateCatalogRoleRequest(null, null, false));

        assertEquals(Set.of(), teamRoles(TEAM));
        assertEquals(1, catalogRoleService.holders(realmName(), CATALOG, "stats").size());
    }

    // the list of the user groups says what each one gives
    @Test
    void userGroupsExposeWhatTheyGive() {
        catalogRoleService.create(realmName(), CATALOG, new CreateCatalogRoleRequest("stats", null, null, true));
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, PRODUCT, new GrantProductRequest(List.of("search"), 300L, QuotaCycle.DAILY));
        teamService.grantCatalogRole(realmName(), ORG, TEAM, CATALOG, "stats");

        UserGroup ops = userGroupService.list(realmName(), ORG).stream()
                .filter(group -> TEAM.equals(group.name()))
                .findFirst().orElseThrow();

        assertEquals(List.of(new TeamProduct(CATALOG, PRODUCT, List.of("search"), List.of("search"), 300L, QuotaCycle.DAILY, Map.of())),
                ops.products());
        assertEquals(List.of(new TeamCatalogRole(CATALOG, "stats")), ops.catalogRoles());
        assertEquals(Set.of(aliceId), ops.memberIds());
    }

    // what the org admins see of the products of their org: display names included
    @Test
    void availableProducts() {
        assertEquals(List.of(new AvailableProduct(CATALOG, PRODUCT, "Shop repository", false, 1000L, QuotaCycle.MONTHLY,
                QuotaLimit.HARD, List.of(new AvailableFeature("search", "Search engine", false, null, null, null)))),
                teamService.availableProducts(realmName(), ORG));
    }

    // --- a metered product: features without access role, a pool of the org per metered feature

    // every feature bought: no access role "billing", each feature a role, one pool per metered feature
    @Test
    void aMeteredProductGivesItsFeaturesAndAPoolPerFeature() {
        assignBilling();

        TeamProduct given = teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, BILLING, GrantProductRequest.allFeatures());

        assertEquals(new TeamProduct(CATALOG, BILLING, null, List.of("dig", "search", "stats"), null, null, Map.of()), given);
        assertEquals(Set.of("billing:stats", "billing:search", "billing:dig"), teamRoles(TEAM));
        Map<String, List<String>> attributes = team(TEAM).getAttributes();
        assertEquals(List.of(SEARCH_POOL), attributes.get(SEARCH_QUOTAS));
        assertEquals(List.of(DIG_POOL), attributes.get(DIG_QUOTAS));
        // no quota of product, no object for stats, which is not metered
        assertNull(attributes.get("prod.billing.quotas"));
        assertNull(attributes.get("prod.billing.stats.quotas"));
        // read back from the role mappings: the features, and no catalog role taken for one
        UserGroup ops = userGroupService.list(realmName(), ORG).stream()
                .filter(group -> TEAM.equals(group.name()))
                .findFirst().orElseThrow();
        assertEquals(List.of(given), ops.products());
        assertEquals(List.of(), ops.catalogRoles());
    }

    // a feature without quota is worth something on its own: the role, no pool
    @Test
    void aMeteredProductWithOnlyAFeatureWithoutQuota() {
        assignBilling();

        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, BILLING, new GrantProductRequest(List.of("stats"), null, null));

        assertEquals(Set.of("billing:stats"), teamRoles(TEAM));
        assertNull(team(TEAM).getAttributes().get(SEARCH_QUOTAS));
        assertNull(team(TEAM).getAttributes().get(DIG_QUOTAS));
    }

    // no quota of team for the product itself on a metered product (only by feature), and at least one feature:
    // without access role, nothing would be given
    @Test
    void grantRefusesAQuotaOfTeamOrNoFeatureOnAMeteredProduct() {
        assignBilling();

        assertThrowsExactly(InvalidRequestException.class, () -> teamService.grantProduct(realmName(), ORG, TEAM,
                CATALOG, BILLING, new GrantProductRequest(null, 300L, null)));
        assertThrowsExactly(InvalidRequestException.class, () -> teamService.grantProduct(realmName(), ORG, TEAM,
                CATALOG, BILLING, new GrantProductRequest(null, null, QuotaCycle.DAILY)));
        assertThrowsExactly(InvalidRequestException.class, () -> teamService.grantProduct(realmName(), ORG, TEAM,
                CATALOG, BILLING, new GrantProductRequest(List.of(), null, null)));
        assertEquals(Set.of(), teamRoles(TEAM));
    }

    // the org no longer buys a metered feature: the team loses it with its pool, and keeps the rest
    @Test
    void aMeteredFeatureNoLongerBoughtLeavesWithItsPool() {
        assignBilling();
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, BILLING, GrantProductRequest.allFeatures());

        productService.assign(realmName(), ORG, CATALOG, BILLING,
                AssignProductRequest.metered(List.of("stats", "search"), Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY))));

        assertEquals(Set.of("billing:stats", "billing:search"), teamRoles(TEAM));
        assertEquals(List.of(SEARCH_POOL), team(TEAM).getAttributes().get(SEARCH_QUOTAS));
        assertNull(team(TEAM).getAttributes().get(DIG_QUOTAS));
    }

    // none of its metered features bought any more: the team keeps its features without quota, nothing special
    @Test
    void noMeteredFeatureBoughtAnyMore() {
        assignBilling();
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, BILLING, GrantProductRequest.allFeatures());

        productService.assign(realmName(), ORG, CATALOG, BILLING, AssignProductRequest.metered(List.of("stats"), Map.of()));

        assertEquals(Set.of("billing:stats"), teamRoles(TEAM));
        assertNull(team(TEAM).getAttributes().get(SEARCH_QUOTAS));
        assertNull(team(TEAM).getAttributes().get(DIG_QUOTAS));
    }

    // the team listed only features the org stopped buying: nothing derived any more for the product, but the choices
    // stay and take effect again when the org buys them again
    @Test
    void featuresListedButNoLongerBoughtComeBackWhenBoughtAgain() {
        assignBilling();
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, BILLING, new GrantProductRequest(List.of("search"), null, null));

        productService.assign(realmName(), ORG, CATALOG, BILLING, AssignProductRequest.metered(List.of("stats"), Map.of()));
        assertEquals(Set.of(), teamRoles(TEAM));
        assertNull(team(TEAM).getAttributes().get(SEARCH_QUOTAS));
        assertEquals(List.of("listed"), team(TEAM).getAttributes().get("grant:prod:billing"));

        assignBilling();
        assertEquals(Set.of("billing:search"), teamRoles(TEAM));
        assertEquals(List.of(SEARCH_POOL), team(TEAM).getAttributes().get(SEARCH_QUOTAS));
    }

    // a feature without quota deleted by the realm owner: the team loses it, keeps the metered ones
    @Test
    void aDeletedFeatureOfAMeteredProduct() {
        assignBilling();
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, BILLING, GrantProductRequest.allFeatures());

        productService.deleteFeature(realmName(), CATALOG, BILLING, "stats");

        assertEquals(Set.of("billing:search", "billing:dig"), teamRoles(TEAM));
        assertEquals(List.of(SEARCH_POOL), team(TEAM).getAttributes().get(SEARCH_QUOTAS));
        assertEquals(List.of(DIG_POOL), team(TEAM).getAttributes().get(DIG_QUOTAS));
    }

    @Test
    void unassignAMeteredProduct() {
        assignBilling();
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, BILLING, GrantProductRequest.allFeatures());

        productService.unassign(realmName(), ORG, CATALOG, BILLING);

        assertEquals(Set.of(), teamRoles(TEAM));
        assertEquals(Map.of(), teamAttributes(TEAM));
    }

    // --- quotas of team by metered feature

    // a quota of team for search: the pool of the team next to the one of the org, for search only. The cycle defaults to
    // the one of the org for the feature, copied
    @Test
    void aQuotaOfTeamForAMeteredFeature() {
        assignBilling();

        TeamProduct given = teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, BILLING, new GrantProductRequest(
                null, null, null, Map.of("search", new TeamFeatureQuota(50L, null))));

        assertEquals(Map.of("search", new FeatureQuota(50L, QuotaCycle.DAILY)), given.featureQuotas());
        assertEquals(Set.of(SEARCH_POOL, SEARCH_TEAM_POOL), Set.copyOf(team(TEAM).getAttributes().get(SEARCH_QUOTAS)));
        assertEquals(List.of(DIG_POOL), team(TEAM).getAttributes().get(DIG_QUOTAS));
        assertEquals(List.of("50"), team(TEAM).getAttributes().get("grant:prod:billing:quota:search"));
        assertEquals(List.of("daily"), team(TEAM).getAttributes().get("grant:prod:billing:quota-cycle:search"));
        // read back by the list of the user groups
        UserGroup ops = userGroupService.list(realmName(), ORG).stream()
                .filter(group -> TEAM.equals(group.name()))
                .findFirst().orElseThrow();
        assertEquals(List.of(given), ops.products());
    }

    // giving the product again replaces the quotas of team: the one no longer asked for leaves with its pool
    @Test
    void grantingAgainReplacesTheQuotasOfFeatures() {
        assignBilling();
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, BILLING, new GrantProductRequest(
                null, null, null, Map.of("search", new TeamFeatureQuota(50L, null))));

        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, BILLING, new GrantProductRequest(
                null, null, null, Map.of("dig", new TeamFeatureQuota(10L, QuotaCycle.MONTHLY))));

        assertEquals(List.of(SEARCH_POOL), team(TEAM).getAttributes().get(SEARCH_QUOTAS));
        assertEquals(Set.of(DIG_POOL, "{\"pool\":\"/ops\",\"quota\":10,\"cycle\":\"monthly\"}"),
                Set.copyOf(team(TEAM).getAttributes().get(DIG_QUOTAS)));
        assertNull(team(TEAM).getAttributes().get("grant:prod:billing:quota:search"));
    }

    // a quota of team only for a metered feature the team gives, and only on a metered product
    @Test
    void grantRefusesAQuotaOfFeatureWithoutItsPool() {
        assignBilling();

        // stats is not metered
        assertThrowsExactly(InvalidRequestException.class, () -> teamService.grantProduct(realmName(), ORG, TEAM,
                CATALOG, BILLING, new GrantProductRequest(null, null, null, Map.of("stats", new TeamFeatureQuota(5L, null)))));
        // dig is not given by the team
        assertThrowsExactly(InvalidRequestException.class, () -> teamService.grantProduct(realmName(), ORG, TEAM,
                CATALOG, BILLING, new GrantProductRequest(List.of("search"), null, null, Map.of("dig", new TeamFeatureQuota(5L, null)))));
        // a simple product has a quota of product, not by feature
        assertThrowsExactly(InvalidRequestException.class, () -> teamService.grantProduct(realmName(), ORG, TEAM,
                CATALOG, PRODUCT, new GrantProductRequest(null, null, null, Map.of("search", new TeamFeatureQuota(5L, null)))));
        assertEquals(Set.of(), teamRoles(TEAM));
    }

    // a member may be in two teams with a quota for the same metered feature: each team carries its own pool
    @Test
    void aMemberMayHaveSeveralQuotasOfTeamForAFeature() {
        assignBilling();
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, BILLING, new GrantProductRequest(
                null, null, null, Map.of("search", new TeamFeatureQuota(50L, null))));
        userGroupService.create(realmName(), ORG, new CreateUserGroupRequest("analysts"));
        userGroupService.addMember(realmName(), ORG, "analysts", aliceId);

        teamService.grantProduct(realmName(), ORG, "analysts", CATALOG, BILLING, new GrantProductRequest(null, null,
                null, Map.of("dig", new TeamFeatureQuota(10L, null), "search", new TeamFeatureQuota(20L, null))));

        assertEquals(Set.of(SEARCH_POOL, "{\"pool\":\"/analysts\",\"quota\":20,\"cycle\":\"daily\"}"),
                Set.copyOf(team("analysts").getAttributes().get(SEARCH_QUOTAS)));
        assertEquals(Set.of(SEARCH_POOL, SEARCH_TEAM_POOL), Set.copyOf(team(TEAM).getAttributes().get(SEARCH_QUOTAS)));
    }

    // revoked: the quotas of features leave with the product
    @Test
    void revokeTakesTheQuotasOfFeaturesAway() {
        assignBilling();
        teamService.grantProduct(realmName(), ORG, TEAM, CATALOG, BILLING, new GrantProductRequest(
                null, null, null, Map.of("search", new TeamFeatureQuota(50L, null))));

        teamService.revokeProduct(realmName(), ORG, TEAM, CATALOG, BILLING);

        assertEquals(Map.of(), teamAttributes(TEAM));
    }

    // what the org admins see of a metered product: the quota of the org per metered feature, no quota of product
    @Test
    void availableMeteredProduct() {
        assignBilling();

        AvailableProduct billing = teamService.availableProducts(realmName(), ORG).stream()
                .filter(product -> BILLING.equals(product.product()))
                .findFirst().orElseThrow();

        assertEquals(new AvailableProduct(CATALOG, BILLING, "Billing", true, null, null, null, List.of(
                new AvailableFeature("dig", null, true, 100L, QuotaCycle.DAILY, QuotaLimit.HARD),
                new AvailableFeature("search", null, true, 200L, QuotaCycle.DAILY, QuotaLimit.HARD),
                new AvailableFeature("stats", null, false, null, null, null))), billing);
    }

    // a soft metered feature reaches the org admin with its rule, next to a hard one
    @Test
    void availableSoftMeteredFeature() {
        productService.create(realmName(), CATALOG, new CreateProductRequest(BILLING, "Billing", null,
                List.of(new Feature("search", null, true), new Feature("dig", null, true)), List.of()));
        productService.assign(realmName(), ORG, CATALOG, BILLING, AssignProductRequest.metered(List.of("search", "dig"),
                Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY, QuotaLimit.SOFT),
                        "dig", new FeatureQuota(100L, QuotaCycle.DAILY, QuotaLimit.HARD))));

        AvailableProduct billing = teamService.availableProducts(realmName(), ORG).stream()
                .filter(product -> BILLING.equals(product.product()))
                .findFirst().orElseThrow();

        assertEquals(List.of(
                new AvailableFeature("dig", null, true, 100L, QuotaCycle.DAILY, QuotaLimit.HARD),
                new AvailableFeature("search", null, true, 200L, QuotaCycle.DAILY, QuotaLimit.SOFT)), billing.boughtFeatures());
    }

    /** The metered product billing, bought with stats, search (200 a day) and dig (100 a day), not read. */
    private void assignBilling() {
        if (productService.list(realmName(), CATALOG).stream().noneMatch(product -> BILLING.equals(product.name()))) {
            productService.create(realmName(), CATALOG, new CreateProductRequest(BILLING, "Billing", null, List.of(
                    new Feature("read", null), new Feature("stats", null),
                    new Feature("search", null, true), new Feature("dig", null, true)), List.of()));
        }
        productService.assign(realmName(), ORG, CATALOG, BILLING, AssignProductRequest.metered(List.of("stats", "search", "dig"),
                Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY), "dig", new FeatureQuota(100L, QuotaCycle.DAILY))));
    }

    private void assign(List<String> boughtFeatures) {
        productService.assign(realmName(), ORG, CATALOG, PRODUCT,
                new AssignProductRequest(1000L, QuotaCycle.MONTHLY, boughtFeatures, Map.of()));
    }

    private String addMember(String email) {
        return memberService.add(realmName(), ORG, new AddMemberRequest(email, "Test", "User")).id();
    }

    private String realmName() {
        return testRealm.name();
    }

    private RealmResource realm() {
        return testRealm.resource();
    }

    private GroupRepresentation team(String name) {
        return realm().getGroupByPath("/" + ORG + "/user-groups/" + name);
    }

    /** Keycloak answers null or an empty map for a group without attributes. */
    private Map<String, List<String>> teamAttributes(String name) {
        Map<String, List<String>> attributes = team(name).getAttributes();
        return attributes == null ? Map.of() : attributes;
    }

    private Set<String> teamRoles(String name) {
        String catalogUuid = realm().clients().findByClientId(CATALOG).get(0).getId();
        return realm().groups().group(team(name).getId()).roles().clientLevel(catalogUuid).listAll().stream()
                .map(RoleRepresentation::getName)
                .collect(Collectors.toSet());
    }
}
