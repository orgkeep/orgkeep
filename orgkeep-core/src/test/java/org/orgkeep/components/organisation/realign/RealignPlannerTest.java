package org.orgkeep.components.organisation.realign;

import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.RoleRepresentation;
import org.orgkeep.api.model.CatalogRoles;
import org.orgkeep.api.model.FeatureQuota;
import org.orgkeep.api.model.OrgProduct;
import org.orgkeep.api.model.QuotaCycle;
import org.orgkeep.api.model.QuotaLimit;
import org.orgkeep.api.model.RealignReport;
import org.orgkeep.api.model.RealignWarning;
import org.orgkeep.api.model.RealignWarningCode;
import org.orgkeep.api.model.RealignedGroup;
import org.orgkeep.api.model.RoleRef;
import org.orgkeep.components.catalog.product.ProductMapper;
import org.orgkeep.components.organisation.realign.OrgSnapshot.Assignment;
import org.orgkeep.components.organisation.realign.OrgSnapshot.CatalogGroup;
import org.orgkeep.components.organisation.realign.OrgSnapshot.CatalogInfo;
import org.orgkeep.components.organisation.realign.OrgSnapshot.GroupState;
import org.orgkeep.components.organisation.realign.OrgSnapshot.MappedRole;
import org.orgkeep.components.organisation.realign.OrgSnapshot.TeamState;
import org.orgkeep.components.organisation.usergroup.team.TeamDerivation;
import org.orgkeep.components.organisation.usergroup.team.TeamMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The planner alone, no Keycloak: a snapshot of the org "acme" built by hand, aligned to start with, then one thing is
 * broken per test. Setup: catalog "prod" with the simple product "shop" (features search and dig, the org bought
 * search, 1000 a month), the metered product "billing" (feature search), the catalog roles "searcher" (grantable) and
 * "anonymous" (reserved); the team "ops" gives "shop". The assignment groups hold their product role, the teams
 * admin and users their org role.
 */
class RealignPlannerTest {
    private static final String ORG_POOL = "{\"pool\":\"/\",\"quota\":1000,\"cycle\":\"monthly\"}";

    private final TeamMapper teamMapper = new TeamMapper() { };
    private final ProductMapper productMapper = new ProductMapper() { };
    private final RealignPlanner planner = new RealignPlanner(teamMapper, productMapper,
            new TeamDerivation(teamMapper, productMapper));

    // ---- teams: derived roles and attributes ----

    @Test
    void anAlignedOrgHasNothingToChange() {
        RealignReport report = report(snapshot());

        assertTrue(report.groups().isEmpty(), report.toString());
        assertTrue(report.warnings().isEmpty());
        assertEquals("acme", report.organisation());
    }

    @Test
    void aMissingDerivedRoleIsGrantedAndAnExtraFeatureRoleRevoked() {
        RealignedGroup ops = changed(snapshot(team("ops", opsAttributes(), prod("shop:dig"))), "/acme/user-groups/ops");

        assertEquals(List.of(new RoleRef("prod", "shop"), new RoleRef("prod", "shop:search")), ops.rolesGranted());
        assertEquals(List.of(new RoleRef("prod", "shop:dig")), ops.rolesRevoked());
        assertTrue(ops.attributesWritten().isEmpty());
    }

    @Test
    void anEditedPoolIsWrittenAgain() {
        Map<String, List<String>> attributes = opsAttributes();
        attributes.put("prod.shop.quotas", List.of("{\"pool\":\"/\",\"quota\":999999,\"cycle\":\"daily\"}"));

        RealignedGroup ops = changed(snapshot(team("ops", attributes, prod("shop", "shop:search"))), "/acme/user-groups/ops");

        assertEquals(List.of("prod.shop.quotas"), ops.attributesWritten());
        assertTrue(ops.attributesRemoved().isEmpty());
        assertTrue(ops.rolesGranted().isEmpty() && ops.rolesRevoked().isEmpty());
    }

    @Test
    void aTeamQuotaWithoutCycleTakesTheCycleOfTheOrg() {
        Map<String, List<String>> attributes = opsAttributes();
        attributes.put("grant:prod:shop:quota", List.of("300"));
        attributes.put("prod.shop.quotas", List.of(ORG_POOL, "{\"pool\":\"/ops\",\"quota\":300,\"cycle\":\"monthly\"}"));

        // already what Orgkeep writes: the cycle is not stored, the pool carries the cycle of the org
        assertTrue(report(snapshot(team("ops", attributes, prod("shop", "shop:search")))).groups().isEmpty());
    }

    @Test
    void aMeteredProductGivesFeaturePoolsAndNoProductPool() {
        Map<String, List<String>> attributes = new HashMap<>();
        attributes.put("grant:prod:billing", List.of("all"));
        attributes.put("grant:prod:billing:quota:search", List.of("50"));
        attributes.put("grant:prod:billing:quota-cycle:search", List.of("daily"));
        // wrong: a metered product has no pool of product
        attributes.put("prod.billing.quotas", List.of(ORG_POOL));

        RealignedGroup ops = changed(snapshot(team("ops", attributes, prod("billing"))), "/acme/user-groups/ops");

        assertEquals(List.of("prod.billing.search.quotas"), ops.attributesWritten());
        assertEquals(List.of("prod.billing.quotas"), ops.attributesRemoved());
        assertEquals(List.of(new RoleRef("prod", "billing:search")), ops.rolesGranted());
        assertEquals(List.of(new RoleRef("prod", "billing")), ops.rolesRevoked());
        Map<String, List<String>> written = group(snapshot(team("ops", attributes, prod("billing"))), "/acme/user-groups/ops").attributes();
        assertEquals(List.of("{\"pool\":\"/\",\"quota\":200,\"cycle\":\"daily\"}",
                "{\"pool\":\"/ops\",\"quota\":50,\"cycle\":\"daily\"}"), written.get("prod.billing.search.quotas"));
    }

    // ---- teams: choices ----

    @Test
    void theChoicesOfAProductNotAssignedAreRemovedWithTheirRolesAndDerivedAttributes() {
        Map<String, List<String>> attributes = opsAttributes();
        attributes.put("grant:sandbox:other", List.of("all"));
        attributes.put("grant:sandbox:other:quota", List.of("5"));
        attributes.put("sandbox.other.quotas", List.of(ORG_POOL));

        RealignedGroup ops = changed(snapshot(team("ops", attributes, prod("shop", "shop:search"), client("sandbox", "other"))),
                "/acme/user-groups/ops");

        assertEquals(List.of("grant:sandbox:other", "grant:sandbox:other:quota", "sandbox.other.quotas"), ops.attributesRemoved());
        assertEquals(List.of(new RoleRef("sandbox", "other")), ops.rolesRevoked());
    }

    @Test
    void aListedChoiceDropsDeletedFeaturesAndKeepsExistingOnesNotBought() {
        Map<String, List<String>> attributes = opsAttributes();
        attributes.put("grant:prod:shop", List.of("listed"));
        attributes.put("grant:prod:shop:features", List.of("search", "gone", "dig"));
        attributes.put("grant:prod:shop:quota:gone", List.of("5"));
        attributes.put("grant:prod:shop:quota-cycle:gone", List.of("daily"));

        GroupPlanView ops = group(snapshot(team("ops", attributes, prod("shop", "shop:search"))), "/acme/user-groups/ops");

        // dig exists but is not bought: it stays, a choice outlives a purchase
        assertEquals(List.of("dig", "search"), ops.attributes().get("grant:prod:shop:features"));
        assertEquals(List.of("grant:prod:shop:quota-cycle:gone", "grant:prod:shop:quota:gone"),
                changed(snapshot(team("ops", attributes, prod("shop", "shop:search"))), "/acme/user-groups/ops").attributesRemoved());
    }

    @Test
    void aMalformedQuotaGoesWithItsCycleAndAnUnknownCycleGoesAlone() {
        Map<String, List<String>> attributes = opsAttributes();
        attributes.put("grant:prod:shop:quota", List.of("lots"));
        attributes.put("grant:prod:shop:quota-cycle", List.of("monthly"));
        RealignedGroup first = changed(snapshot(team("ops", attributes, prod("shop", "shop:search"))), "/acme/user-groups/ops");
        assertEquals(List.of("grant:prod:shop:quota", "grant:prod:shop:quota-cycle"), first.attributesRemoved());

        attributes.put("grant:prod:shop:quota", List.of("300"));
        attributes.put("grant:prod:shop:quota-cycle", List.of("hourly"));
        attributes.put("prod.shop.quotas", List.of(ORG_POOL, "{\"pool\":\"/ops\",\"quota\":300,\"cycle\":\"monthly\"}"));
        RealignedGroup second = changed(snapshot(team("ops", attributes, prod("shop", "shop:search"))), "/acme/user-groups/ops");
        assertEquals(List.of("grant:prod:shop:quota-cycle"), second.attributesRemoved());
        assertTrue(second.attributesWritten().isEmpty());
    }

    @Test
    void anUnknownGrantValueIsRewrittenToAllAndAnUnknownGrantKeyRemoved() {
        Map<String, List<String>> attributes = opsAttributes();
        attributes.put("grant:prod:shop", List.of("everything"));
        attributes.put("grant:prod:shop:colour", List.of("red"));
        attributes.put("grant:oops", List.of("x"));

        RealignedGroup ops = changed(snapshot(team("ops", attributes, prod("shop", "shop:search"))), "/acme/user-groups/ops");

        assertEquals(List.of("grant:prod:shop"), ops.attributesWritten());
        assertEquals(List.of("grant:oops", "grant:prod:shop:colour"), ops.attributesRemoved());
    }

    // ---- teams: role mappings ----

    @Test
    void anAssignableCatalogRoleIsKeptAndTheOthersRevoked() {
        RealignedGroup ops = changed(snapshot(team("ops", opsAttributes(),
                prod("shop", "shop:search", "searcher", "anonymous", "ghost"), client("sandbox", "x"))), "/acme/user-groups/ops");

        // "ghost" is a role created outside of Orgkeep, in no way assignable; sandbox has no assignment
        assertEquals(List.of(new RoleRef("prod", "anonymous"), new RoleRef("prod", "ghost"), new RoleRef("sandbox", "x")),
                ops.rolesRevoked());
        assertTrue(ops.rolesGranted().isEmpty());
    }

    @Test
    void adminAndUsersGetTheirOrgRoleBackAndOtherTeamsHaveNone() {
        OrgSnapshot snapshot = snapshot(team("admin", Map.of()), team("users", Map.of(), client("org-acme", "org-admin")),
                team("ops", opsAttributes(), prod("shop", "shop:search"), client("org-acme", "org-owner")));

        assertEquals(List.of(new RoleRef("org-acme", "org-admin")), changed(snapshot, "/acme/user-groups/admin").rolesGranted());
        RealignedGroup users = changed(snapshot, "/acme/user-groups/users");
        assertEquals(List.of(new RoleRef("org-acme", "org-user")), users.rolesGranted());
        assertEquals(List.of(new RoleRef("org-acme", "org-admin")), users.rolesRevoked());
        assertEquals(List.of(new RoleRef("org-acme", "org-owner")), changed(snapshot, "/acme/user-groups/ops").rolesRevoked());
    }

    // the manager role of a team is a role of the org client like org-admin: on a team group it would make every member
    // a manager, so it is revoked like any other org role the team should not hold
    @Test
    void aManagerRoleMappedOnATeamGroupIsRevoked() {
        OrgSnapshot snapshot = snapshot(team("admin", Map.of(), client("org-acme", "org-admin")),
                team("users", Map.of(), client("org-acme", "org-user")),
                team("ops", opsAttributes(), prod("shop", "shop:search"), client("org-acme", "team-manager:ops")));

        assertEquals(List.of(new RoleRef("org-acme", "team-manager:ops")),
                changed(snapshot, "/acme/user-groups/ops").rolesRevoked());
    }

    @Test
    void foreignRolesAreRevokedRealmRolesFirst() {
        RealignedGroup ops = changed(snapshot(team("ops", opsAttributes(), prod("shop", "shop:search"),
                realm("beta"), client("realm-management", "realm-admin"), client("org-beta", "org-admin"))),
                "/acme/user-groups/ops");

        assertEquals(List.of(new RoleRef(null, "beta"), new RoleRef("org-beta", "org-admin"),
                new RoleRef("realm-management", "realm-admin")), ops.rolesRevoked());
    }

    // ---- teams: foreign attributes, subgroups ----

    @Test
    void foreignAttributesAreRemoved() {
        Map<String, List<String>> attributes = opsAttributes();
        attributes.put("attr.contract_id", List.of("secret-1234"));
        attributes.put("website", List.of("https://evil.example"));
        attributes.put("prod.billing.quotas", List.of(ORG_POOL));

        RealignedGroup ops = changed(snapshot(team("ops", attributes, prod("shop", "shop:search"))), "/acme/user-groups/ops");

        assertEquals(List.of("attr.contract_id", "prod.billing.quotas", "website"), ops.attributesRemoved());
        // names only, never values
        assertTrue(!ops.toString().contains("secret-1234") && !ops.toString().contains("evil.example"));
    }

    @Test
    void aSubgroupOfATeamIsAWarningAndNothingIsPlannedForIt() {
        OrgSnapshot snapshot = snapshot(new TeamState(group("ops", opsAttributes(), prod("shop", "shop:search")),
                List.of("/acme/user-groups/ops/interns", "/acme/user-groups/ops/guests")));

        RealignReport report = report(snapshot);

        assertTrue(report.groups().isEmpty());
        assertEquals(List.of(new RealignWarning("/acme/user-groups/ops/guests", RealignWarningCode.SUBGROUP, null),
                new RealignWarning("/acme/user-groups/ops/interns", RealignWarningCode.SUBGROUP, null)), report.warnings());
    }

    // ---- parents ----

    @Test
    void theRootKeepsItsTwoFactorRolesOnly() {
        OrgSnapshot snapshot = base(parent("/acme", realm("otp-enforced"), realm("beta"), realm("otp-required")),
                parent("/acme/user-groups", client("org-acme", "org-user")), parent("/acme/catalogs", realm("beta")),
                parent("/acme/catalogs/prod", client("prod", "searcher")), List.of(team("admin", Map.of(), client("org-acme", "org-admin")), team("users", Map.of(), client("org-acme", "org-user"))));

        RealignReport report = report(snapshot);

        assertEquals(List.of("/acme", "/acme/user-groups", "/acme/catalogs", "/acme/catalogs/prod"),
                report.groups().stream().map(RealignedGroup::path).toList());
        assertEquals(List.of(new RoleRef(null, "beta")), report.groups().get(0).rolesRevoked());
        assertEquals(List.of(new RoleRef("org-acme", "org-user")), report.groups().get(1).rolesRevoked());
        assertEquals(List.of(new RoleRef(null, "beta")), report.groups().get(2).rolesRevoked());
        assertEquals(List.of(new RoleRef("prod", "searcher")), report.groups().get(3).rolesRevoked());
    }

    @Test
    void theServiceAccountsAndOwnersGroupsLoseEveryRole() {
        OrgSnapshot aligned = snapshot();
        OrgSnapshot snapshot = new OrgSnapshot("acme", aligned.root(), aligned.userGroups(), aligned.catalogs(),
                parent("/acme/service-accounts", realm("beta"), client("org-acme", "org-admin")),
                parent("/acme/owners", client("realm-management", "realm-admin")), aligned.catalogGroups(),
                aligned.teams(), aligned.catalogInfos(), aligned.orgRoles());

        RealignReport report = report(snapshot);

        assertEquals(List.of("/acme/service-accounts", "/acme/owners"),
                report.groups().stream().map(RealignedGroup::path).toList());
        assertEquals(List.of(new RoleRef(null, "beta"), new RoleRef("org-acme", "org-admin")),
                report.groups().get(0).rolesRevoked());
        assertEquals(List.of(new RoleRef("realm-management", "realm-admin")), report.groups().get(1).rolesRevoked());
        assertTrue(planner.plan(snapshot).groups().stream().allMatch(group -> group.attributes() == null));
    }

    @Test
    void anAssignmentGroupGetsItsProductRoleBackAndLosesTheOthers() {
        OrgSnapshot present = snapshotWithAssignmentRoles("shop");
        assertTrue(report(present).groups().isEmpty());

        RealignedGroup restored = changed(snapshotWithAssignmentRoles(), "/acme/catalogs/prod/shop");
        assertEquals(List.of(new RoleRef("prod", "shop")), restored.rolesGranted());

        RealignedGroup extra = changed(snapshotWithAssignmentRoles("shop", "searcher"), "/acme/catalogs/prod/shop");
        assertEquals(List.of(new RoleRef("prod", "searcher")), extra.rolesRevoked());
        assertTrue(extra.rolesGranted().isEmpty());
        // the attributes of an assignment group are never written
        assertTrue(extra.attributesWritten().isEmpty() && extra.attributesRemoved().isEmpty());
        assertTrue(planner.plan(snapshotWithAssignmentRoles("shop", "searcher")).groups().get(0).attributes() == null);
    }

    @Test
    void theReportIsOrderedParentsFirstThenTeamsByName() {
        OrgSnapshot snapshot = base(parent("/acme", realm("beta")), parent("/acme/user-groups"), parent("/acme/catalogs"),
                parent("/acme/catalogs/prod"),
                List.of(team("zeta", Map.of(), realm("b"), realm("a"), client("prod", "x"), client("org-b", "y")),
                        team("admin", Map.of(), realm("a")), team("users", Map.of())));

        RealignReport report = report(snapshot);

        assertEquals(List.of("/acme", "/acme/user-groups/admin", "/acme/user-groups/users", "/acme/user-groups/zeta"),
                report.groups().stream().map(RealignedGroup::path).toList());
        assertEquals(List.of(new RoleRef(null, "a"), new RoleRef(null, "b"), new RoleRef("org-b", "y"), new RoleRef("prod", "x")),
                report.groups().get(3).rolesRevoked());
    }

    @Test
    void anUnreadableCatalogLeavesItsRolesAndDerivedAttributesOnTheTeamsAndIsReported() {
        Map<String, List<String>> attributes = opsAttributes();
        attributes.put("prod.shop.quotas", List.of("{\"pool\":\"/\",\"quota\":999999,\"cycle\":\"daily\"}"));
        attributes.put("grant:prod:shop:quota", List.of("lots"));
        // a team that does not give the product still holds a derived attribute of the catalog
        Map<String, List<String>> idle = new HashMap<>();
        idle.put("prod.shop.quotas", List.of(ORG_POOL));
        idle.put("attr.x", List.of("1"));
        OrgSnapshot readable = snapshot(team("ops", attributes, prod("shop", "shop:dig", "anonymous")),
                team("idle", idle, prod("shop")), team("extra", Map.of("attr.y", List.of("1")), realm("beta")));
        OrgSnapshot unreadable = new OrgSnapshot("acme", readable.root(), readable.userGroups(), readable.catalogs(),
                readable.serviceAccounts(), readable.owners(), readable.catalogGroups(), readable.teams(), Map.of(),
                readable.orgRoles(), Set.of("prod"));

        RealignReport report = report(unreadable);

        assertEquals(List.of(new RealignWarning("/acme/catalogs/prod", RealignWarningCode.CATALOG_UNREADABLE, null)),
                report.warnings());
        // ops: roles and pool untouched, but its choices are still normalised (a quota that is not a number goes)
        RealignedGroup ops = changed(unreadable, "/acme/user-groups/ops");
        assertEquals(List.of("grant:prod:shop:quota"), ops.attributesRemoved());
        assertTrue(ops.attributesWritten().isEmpty() && ops.rolesGranted().isEmpty() && ops.rolesRevoked().isEmpty());
        // idle: the derived attribute of the catalog stays, the other attribute goes, the role stays
        RealignedGroup idleGroup = changed(unreadable, "/acme/user-groups/idle");
        assertEquals(List.of("attr.x"), idleGroup.attributesRemoved());
        assertTrue(idleGroup.rolesRevoked().isEmpty());
        // the rest of the org is realigned normally
        assertEquals(List.of(new RoleRef(null, "beta")), changed(unreadable, "/acme/user-groups/extra").rolesRevoked());
        assertEquals(List.of("attr.y"), changed(unreadable, "/acme/user-groups/extra").attributesRemoved());
    }

    // ---- fixtures ----

    private RealignReport report(OrgSnapshot snapshot) {
        return planner.plan(snapshot).report("acme", false);
    }

    private RealignedGroup changed(OrgSnapshot snapshot, String path) {
        return report(snapshot).groups().stream().filter(group -> path.equals(group.path())).findFirst()
                .orElseThrow(() -> new AssertionError("no change planned for " + path + ": " + report(snapshot)));
    }

    /** The plan of one group, for the attribute map it writes. */
    private GroupPlanView group(OrgSnapshot snapshot, String path) {
        return planner.plan(snapshot).groups().stream().filter(group -> path.equals(group.path())).findFirst()
                .map(plan -> new GroupPlanView(plan.attributes()))
                .orElseThrow(() -> new AssertionError("no change planned for " + path));
    }

    private record GroupPlanView(Map<String, List<String>> attributes) { }

    private static Map<String, List<String>> opsAttributes() {
        Map<String, List<String>> attributes = new HashMap<>();
        attributes.put("grant:prod:shop", List.of("all"));
        attributes.put("prod.shop.quotas", List.of(ORG_POOL));
        return attributes;
    }

    private static MappedRole client(String clientId, String name) {
        return new MappedRole(clientId, "uuid-" + clientId, "id-" + clientId + "-" + name, name);
    }

    private static MappedRole realm(String name) {
        return new MappedRole(null, null, "id-realm-" + name, name);
    }

    /** Roles of the catalog "prod". */
    private static MappedRole[] prod(String... names) {
        MappedRole[] roles = new MappedRole[names.length];
        for (int i = 0; i < names.length; i++) {
            roles[i] = client("prod", names[i]);
        }
        return roles;
    }

    private static GroupState group(String name, Map<String, List<String>> attributes, MappedRole... roles) {
        return new GroupState("id-" + name, "/acme/user-groups/" + name, name, attributes, List.of(roles));
    }

    private static TeamState team(String name, Map<String, List<String>> attributes, MappedRole... roles) {
        return new TeamState(group(name, attributes, roles), List.of());
    }

    /** A team with its roles given as arrays too, so that prod(...) can sit next to single roles. */
    private static TeamState team(String name, Map<String, List<String>> attributes, MappedRole[] first, MappedRole... others) {
        List<MappedRole> roles = new ArrayList<>(List.of(first));
        roles.addAll(List.of(others));
        return team(name, attributes, roles.toArray(new MappedRole[0]));
    }

    private static GroupState parent(String path, MappedRole... roles) {
        return new GroupState("id" + path, path, path.substring(path.lastIndexOf('/') + 1), Map.of(), List.of(roles));
    }

    private OrgSnapshot snapshot(TeamState... extraTeams) {
        // admin, users and the team given first replace the defaults of the same name
        Map<String, TeamState> teams = new java.util.TreeMap<>();
        teams.put("admin", team("admin", Map.of(), client("org-acme", "org-admin")));
        teams.put("users", team("users", Map.of(), client("org-acme", "org-user")));
        teams.put("ops", team("ops", opsAttributes(), prod("shop", "shop:search")));
        for (TeamState team : extraTeams) {
            teams.put(team.group().name(), team);
        }
        return base(parent("/acme"), parent("/acme/user-groups"), parent("/acme/catalogs"), parent("/acme/catalogs/prod"),
                new ArrayList<>(teams.values()));
    }

    private OrgSnapshot snapshotWithAssignmentRoles(String... roles) {
        OrgSnapshot snapshot = snapshot();
        return withShopAssignmentRoles(snapshot, prod(roles));
    }

    private OrgSnapshot withShopAssignmentRoles(OrgSnapshot snapshot, MappedRole... roles) {
        CatalogGroup catalogGroup = snapshot.catalogGroups().get(0);
        List<Assignment> assignments = new ArrayList<>(catalogGroup.assignments());
        Assignment shop = assignments.get(1);
        GroupState group = shop.group();
        assignments.set(1, new Assignment(new GroupState(group.id(), group.path(), group.name(), group.attributes(), List.of(roles)),
                shop.product()));
        return new OrgSnapshot("acme", snapshot.root(), snapshot.userGroups(), snapshot.catalogs(),
                snapshot.serviceAccounts(), snapshot.owners(), List.of(new CatalogGroup(catalogGroup.group(), "prod", assignments)), snapshot.teams(),
                snapshot.catalogInfos(), snapshot.orgRoles());
    }

    private OrgSnapshot base(GroupState root, GroupState userGroups, GroupState catalogs, GroupState prodGroup,
                             List<TeamState> teams) {
        OrgProduct shop = new OrgProduct("prod", "shop", "id-shop", 1000L, QuotaCycle.MONTHLY, QuotaLimit.HARD,
                List.of("search"), Map.of(), Map.of());
        OrgProduct billing = new OrgProduct("prod", "billing", "id-billing", null, null, null, List.of("search"),
                Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY)), Map.of());
        List<Assignment> assignments = List.of(
                new Assignment(new GroupState("id-billing", "/acme/catalogs/prod/billing", "billing", Map.of(),
                        List.of(client("prod", "billing"))), billing),
                new Assignment(new GroupState("id-shop", "/acme/catalogs/prod/shop", "shop", Map.of(),
                        List.of(client("prod", "shop"))), shop));
        return new OrgSnapshot("acme", root, userGroups, catalogs, parent("/acme/service-accounts"), parent("/acme/owners"),
                List.of(new CatalogGroup(prodGroup, "prod", assignments)), teams,
                Map.of("prod", new CatalogInfo("prod", "uuid-prod", catalogRoles())),
                Map.of("org-admin", client("org-acme", "org-admin"), "org-user", client("org-acme", "org-user")));
    }

    private static List<RoleRepresentation> catalogRoles() {
        return List.of(role("shop", CatalogRoles.TYPE_PRODUCT, null, false, false),
                role("shop:search", CatalogRoles.TYPE_FEATURE, "shop", false, false),
                role("shop:dig", CatalogRoles.TYPE_FEATURE, "shop", false, false),
                role("billing", CatalogRoles.TYPE_PRODUCT, null, false, false),
                role("billing:search", CatalogRoles.TYPE_FEATURE, "billing", true, false),
                role("searcher", CatalogRoles.TYPE_CATALOG_ROLE, null, false, true),
                role("anonymous", CatalogRoles.TYPE_CATALOG_ROLE, null, false, false));
    }

    private static RoleRepresentation role(String name, String type, String product, boolean metered, boolean grantable) {
        RoleRepresentation role = new RoleRepresentation();
        role.setId("id-prod-" + name);
        role.setName(name);
        Map<String, List<String>> attributes = new HashMap<>();
        attributes.put(CatalogRoles.TYPE, List.of(type));
        if (product != null) {
            attributes.put(CatalogRoles.PRODUCT, List.of(product));
            attributes.put(CatalogRoles.METERED, List.of(String.valueOf(metered)));
        }
        if (CatalogRoles.TYPE_CATALOG_ROLE.equals(type)) {
            attributes.put(CatalogRoles.ORG_GRANTABLE, List.of(String.valueOf(grantable)));
        }
        role.setAttributes(attributes);
        return role;
    }
}
