package org.orgkeep.components.organisation.usergroup;

import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.ServiceAccountService;
import org.orgkeep.api.UserGroupService;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateServiceAccountRequest;
import org.orgkeep.api.model.CreateUserGroupRequest;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.web.CurrentRealm;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mockito.Mockito;

import java.util.List;
import java.util.Set;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

/**
 * Team managers over HTTP: who may call what. The roles in @TestSecurity use the form produced by OrgRolesAugmentor,
 * "org-{org}:{role}" (the manager role of a team is "org-acme:team-manager:ops"). The security is checked without a
 * token from Keycloak, as in the other resource tests; what the services do in Keycloak is in TeamManagersTest.
 * <p>
 * Fixture: orgs acme (teams ops and sales; Paul and Erin are members, Paul is in ops; a service account "batch") and
 * globex (team ops). Callers, one per line of the matrix:
 * <pre>
 * caller                         naming  team ops  team sales  user-groups list, teams, service accounts, products
 * org admin of acme              204     200       200         200 / 204
 * realm owner                    204     200       200         200 / 204
 * manager of acme/ops            403     200       403         403
 * manager of globex/ops          403     403       403         403
 * org user of acme               403     403       403         403
 * admin of globex                403     403       403         403
 * </pre>
 * One realm for the whole class (@BeforeAll); the orgs are rebuilt before every test and torn down after it.
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TeamManagersResourceTest {
    private static final String TEAM = "/api/organisations/{org}/user-groups/{group}";
    private static final String MANAGER = TEAM + "/managers/{userId}";
    private static final String MANAGER_LIST = TEAM + "/managers";
    private static final String MEMBER = TEAM + "/members/{userId}";
    private static final String MANAGER_OF_OPS = "org-acme:team-manager:ops";

    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject UserGroupService userGroupService;
    @Inject ServiceAccountService serviceAccountService;
    @InjectMock CurrentRealm currentRealm;

    private TestRealm testRealm;
    private String paulId;
    private String erinId;
    private String batchUserId;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
    }

    @BeforeEach
    void setUpFixture() {
        Mockito.when(currentRealm.name()).thenReturn(testRealm.name());
        String realm = testRealm.name();
        orgService.create(realm, new CreateOrgRequest("acme", Set.of(), null, null));
        orgService.create(realm, new CreateOrgRequest("globex", Set.of(), null, null));
        paulId = memberService.add(realm, "acme", new AddMemberRequest("paul@acme.test", "Paul", "Test")).id();
        erinId = memberService.add(realm, "acme", new AddMemberRequest("erin@acme.test", "Erin", "Test")).id();
        userGroupService.create(realm, "acme", new CreateUserGroupRequest("ops"));
        userGroupService.create(realm, "acme", new CreateUserGroupRequest("sales"));
        userGroupService.create(realm, "globex", new CreateUserGroupRequest("ops"));
        userGroupService.addMember(realm, "acme", "ops", paulId);
        batchUserId = serviceAccountService.create(realm, "acme", new CreateServiceAccountRequest("batch", null, null))
                .serviceAccount().userId();
    }

    @AfterEach
    void cleanUp() {
        for (String org : List.of("acme", "globex")) {
            try {
                orgService.delete(testRealm.name(), org);
            } catch (OrgNotFoundException ignored) {
                // not created by this test
            }
        }
        testRealm.resource().users().list(0, 1000)
                .forEach(user -> testRealm.resource().users().get(user.getId()).remove());
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    // --- naming managers: org admins and the realm owner only

    @Test
    @TestSecurity(user = "bob", roles = "org-acme:org-admin")
    void anOrgAdminNamesAManagerAndTheTeamShowsIt() {
        given().when().put(MANAGER, "acme", "ops", erinId).then().statusCode(204);

        given().when().get(TEAM, "acme", "ops")
                .then().statusCode(200)
                .body("managerIds", contains(erinId))
                // a manager does not have to be in the team
                .body("memberIds", contains(paulId));
    }

    @Test
    @TestSecurity(user = "alice", roles = "realm-owner")
    void theRealmOwnerNamesAManager() {
        given().when().put(MANAGER, "acme", "ops", erinId).then().statusCode(204);
    }

    @Test
    @TestSecurity(user = "bob", roles = "org-acme:org-admin")
    void namingTwiceIsFineAndStoppingIsIdempotent() {
        given().when().put(MANAGER, "acme", "ops", erinId).then().statusCode(204);
        given().when().put(MANAGER, "acme", "ops", erinId).then().statusCode(204);
        given().when().get(TEAM, "acme", "ops").then().body("managerIds", contains(erinId));

        given().when().delete(MANAGER, "acme", "ops", erinId).then().statusCode(204);
        given().when().delete(MANAGER, "acme", "ops", erinId).then().statusCode(204);
        given().when().get(TEAM, "acme", "ops").then().body("managerIds", empty());
    }

    @Test
    @TestSecurity(user = "bob", roles = "org-acme:org-admin")
    void anOrgAdminListsTheManagersSortedWithTheTeamMemberShape() {
        given().when().put(MANAGER, "acme", "ops", erinId).then().statusCode(204);
        given().when().put(MANAGER, "acme", "ops", paulId).then().statusCode(204);

        given().when().get(MANAGER_LIST, "acme", "ops")
                .then().statusCode(200)
                .body("username", contains("erin@acme.test", "paul@acme.test"))
                .body("[0].id", equalTo(erinId))
                .body("[0].firstName", equalTo("Erin"))
                .body("[0].enabled", equalTo(true))
                .body("[0].keySet()", containsInAnyOrder("id", "username", "email", "firstName", "lastName", "enabled"));
    }

    @Test
    @TestSecurity(user = "alice", roles = "realm-owner")
    void theRealmOwnerListsTheManagersAndGetsNothingForPredefinedOrUnmanagedTeams() {
        given().when().get(MANAGER_LIST, "acme", "ops").then().statusCode(200).body("$", empty());
        given().when().get(MANAGER_LIST, "acme", "admin").then().statusCode(200).body("$", empty());
        given().when().get(MANAGER_LIST, "acme", "users").then().statusCode(200).body("$", empty());
        given().when().get(MANAGER_LIST, "acme", "nope").then().statusCode(404);
        given().when().get(MANAGER_LIST, "nope", "ops").then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "paul", roles = {"org-acme:org-user", MANAGER_OF_OPS})
    void aManagerCannotListTheManagers() {
        given().when().get(MANAGER_LIST, "acme", "ops").then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "carol", roles = "org-acme:org-user")
    void anOrgUserCannotListTheManagers() {
        given().when().get(MANAGER_LIST, "acme", "ops").then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "mallory", roles = "org-globex:org-admin")
    void anAdminOfAnotherOrgCannotListTheManagers() {
        given().when().get(MANAGER_LIST, "acme", "ops").then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "paul", roles = {"org-acme:org-user", MANAGER_OF_OPS})
    void aManagerCannotNameManagers() {
        given().when().put(MANAGER, "acme", "ops", erinId).then().statusCode(403);
        given().when().delete(MANAGER, "acme", "ops", erinId).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "carol", roles = "org-acme:org-user")
    void anOrgUserCannotNameManagers() {
        given().when().put(MANAGER, "acme", "ops", erinId).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "mallory", roles = "org-globex:org-admin")
    void anAdminOfAnotherOrgCannotNameManagers() {
        given().when().put(MANAGER, "acme", "ops", erinId).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "bob", roles = "org-acme:org-admin")
    void thePredefinedTeamsHaveNoManager() {
        given().when().put(MANAGER, "acme", "admin", erinId).then().statusCode(409);
        given().when().put(MANAGER, "acme", "users", erinId).then().statusCode(409);
        given().when().delete(MANAGER, "acme", "admin", erinId).then().statusCode(409);
    }

    @Test
    @TestSecurity(user = "bob", roles = "org-acme:org-admin")
    void anUnknownTeamOrUserOrAServiceAccountIsNotFound() {
        given().when().put(MANAGER, "acme", "nope", erinId).then().statusCode(404);
        given().when().put(MANAGER, "acme", "ops", "00000000-0000-0000-0000-000000000000").then().statusCode(404);
        given().when().put(MANAGER, "acme", "ops", batchUserId).then().statusCode(404);
        given().when().delete(MANAGER, "acme", "nope", erinId).then().statusCode(404);
    }

    // a member of another org is not a member of this one
    @Test
    @TestSecurity(user = "bob", roles = "org-acme:org-admin")
    void aUserOfAnotherOrgIsNotFound() {
        String stranger = memberService.add(testRealm.name(), "globex", new AddMemberRequest("gina@globex.test", "Gina", "Test")).id();
        given().when().put(MANAGER, "acme", "ops", stranger).then().statusCode(404);
    }

    // --- what a manager reads and does on the team they manage

    @Test
    @TestSecurity(user = "paul", roles = {"org-acme:org-user", MANAGER_OF_OPS})
    void theManagerReadsTheirTeamAndItsMembers() {
        given().when().get(TEAM, "acme", "ops")
                .then().statusCode(200)
                .body("name", equalTo("ops"))
                .body("products", empty())
                .body("catalogRoles", empty())
                .body("memberIds", contains(paulId));

        // the shape of TeamMember: what is needed to recognise a person, nothing else
        given().when().get(TEAM + "/members", "acme", "ops")
                .then().statusCode(200)
                .body("id", contains(paulId))
                .body("[0].username", equalTo("paul@acme.test"))
                .body("[0].email", equalTo("paul@acme.test"))
                .body("[0].firstName", equalTo("Paul"))
                .body("[0].lastName", equalTo("Test"))
                .body("[0].enabled", equalTo(true))
                .body("[0].role", nullValue())
                .body("[0].suspension", nullValue())
                .body("[0].accountId", nullValue());
    }

    @Test
    @TestSecurity(user = "paul", roles = {"org-acme:org-user", MANAGER_OF_OPS})
    void theManagerAddsAndRemovesMembersOfTheirTeam() {
        given().when().put(MEMBER, "acme", "ops", erinId).then().statusCode(204);
        given().when().get(TEAM + "/members", "acme", "ops").then().body("id", hasItem(erinId));

        // themselves included
        given().when().delete(MEMBER, "acme", "ops", paulId).then().statusCode(204);
        given().when().delete(MEMBER, "acme", "ops", erinId).then().statusCode(204);
        given().when().get(TEAM + "/members", "acme", "ops").then().body("$", empty());
    }

    @Test
    @TestSecurity(user = "paul", roles = {"org-acme:org-user", MANAGER_OF_OPS})
    void theManagerSearchesTheMembersWhoAreNotInTheTeam() {
        // paul is in the team, erin is not, the service account is never offered
        given().queryParam("search", "@acme.test").when().get(TEAM + "/candidates", "acme", "ops")
                .then().statusCode(200)
                .body("total", equalTo(1))
                .body("items.id", contains(erinId))
                .body("items[0].username", equalTo("erin@acme.test"));
    }

    @Test
    @TestSecurity(user = "paul", roles = {"org-acme:org-user", MANAGER_OF_OPS})
    void candidatesNeedASearch() {
        given().when().get(TEAM + "/candidates", "acme", "ops").then().statusCode(400);
        given().queryParam("search", " ").when().get(TEAM + "/candidates", "acme", "ops").then().statusCode(400);
    }

    @Test
    @TestSecurity(user = "bob", roles = "org-acme:org-admin")
    void anOrgAdminReachesTheSameEndpoints() {
        given().when().get(TEAM, "acme", "sales").then().statusCode(200);
        given().when().get(TEAM + "/members", "acme", "sales").then().statusCode(200);
        given().queryParam("search", "paul").when().get(TEAM + "/candidates", "acme", "sales").then().statusCode(200);
        given().when().put(MEMBER, "acme", "sales", erinId).then().statusCode(204);
        given().when().delete(MEMBER, "acme", "sales", erinId).then().statusCode(204);
    }

    @Test
    @TestSecurity(user = "alice", roles = "realm-owner")
    void theRealmOwnerReachesTheSameEndpoints() {
        given().when().get(TEAM, "acme", "sales").then().statusCode(200);
        given().when().put(MEMBER, "acme", "sales", erinId).then().statusCode(204);
    }

    @Test
    @TestSecurity(user = "bob", roles = "org-acme:org-admin")
    void anUnknownTeamIsNotFoundOnTheTeamEndpoints() {
        given().when().get(TEAM, "acme", "nope").then().statusCode(404);
        given().when().get(TEAM + "/members", "acme", "nope").then().statusCode(404);
        given().queryParam("search", "paul").when().get(TEAM + "/candidates", "acme", "nope").then().statusCode(404);
    }

    // --- what a manager does not reach

    @Test
    @TestSecurity(user = "paul", roles = {"org-acme:org-user", MANAGER_OF_OPS})
    void theManagerOfAnotherTeamOfTheSameOrgGets403() {
        given().when().get(TEAM, "acme", "sales").then().statusCode(403);
        given().when().get(TEAM + "/members", "acme", "sales").then().statusCode(403);
        given().queryParam("search", "x").when().get(TEAM + "/candidates", "acme", "sales").then().statusCode(403);
        given().when().put(MEMBER, "acme", "sales", erinId).then().statusCode(403);
        given().when().delete(MEMBER, "acme", "sales", erinId).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "paul", roles = {"org-acme:org-user", MANAGER_OF_OPS})
    void theManagerOfTheSameTeamNameInAnotherOrgGets403() {
        given().when().get(TEAM, "globex", "ops").then().statusCode(403);
        given().when().put(MEMBER, "globex", "ops", erinId).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "carol", roles = "org-acme:org-user")
    void anOrgUserGets403OnTheTeamEndpoints() {
        given().when().get(TEAM, "acme", "ops").then().statusCode(403);
        given().when().get(TEAM + "/members", "acme", "ops").then().statusCode(403);
        given().when().put(MEMBER, "acme", "ops", erinId).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "mallory", roles = "org-globex:org-admin")
    void anAdminOfAnotherOrgGets403OnTheTeamEndpoints() {
        given().when().get(TEAM, "acme", "ops").then().statusCode(403);
        given().when().delete(MEMBER, "acme", "ops", paulId).then().statusCode(403);
    }

    @Test
    void withoutATokenGets401() {
        given().when().get(TEAM, "acme", "ops").then().statusCode(401);
        given().when().get("/api/organisations/acme/managed-teams").then().statusCode(401);
    }

    // everything else about a team stays with the org admins: a manager gets 403, not 404
    @Test
    @TestSecurity(user = "paul", roles = {"org-acme:org-user", MANAGER_OF_OPS})
    void theManagerGets403OnEverythingThatChangesWhatTheTeamGives() {
        given().when().get("/api/organisations/acme/user-groups").then().statusCode(403);
        given().contentType("application/json").body(new CreateUserGroupRequest("new"))
                .when().post("/api/organisations/acme/user-groups").then().statusCode(403);
        given().when().delete(TEAM, "acme", "ops").then().statusCode(403);
        given().when().put(TEAM + "/service-accounts/batch", "acme", "ops").then().statusCode(403);
        given().when().delete(TEAM + "/service-accounts/batch", "acme", "ops").then().statusCode(403);
        given().contentType("application/json").body("{}")
                .when().put(TEAM + "/products/prod/shop", "acme", "ops").then().statusCode(403);
        given().when().delete(TEAM + "/products/prod/shop", "acme", "ops").then().statusCode(403);
        given().when().put(TEAM + "/catalogs/prod/roles/searcher", "acme", "ops").then().statusCode(403);
        given().when().get("/api/organisations/acme/members").then().statusCode(403);
        given().when().get("/api/organisations/acme/products").then().statusCode(403);
        given().when().get("/api/organisations/acme/catalogs").then().statusCode(403);
    }

    // --- the list of the teams the caller manages

    @Test
    @TestSecurity(user = "paul", roles = {"org-acme:org-user", "org-acme:team-manager:sales", MANAGER_OF_OPS})
    void managedTeamsListsTheTeamsOfTheCallerSorted() {
        given().when().get("/api/organisations/acme/managed-teams")
                .then().statusCode(200)
                .body("$", contains("ops", "sales"));
    }

    // an org admin who manages nothing gets an empty list (the list of the teams is theirs)
    @Test
    @TestSecurity(user = "bob", roles = "org-acme:org-admin")
    void managedTeamsIsEmptyForAnOrgAdminWithoutManagerRoles() {
        given().when().get("/api/organisations/acme/managed-teams").then().statusCode(200).body("$", empty());
    }

    // the roles of another org are not shown, and nothing says whether the org exists
    @Test
    @TestSecurity(user = "paul", roles = {"org-acme:org-user", MANAGER_OF_OPS})
    void managedTeamsIsEmptyForAnotherOrg() {
        given().when().get("/api/organisations/globex/managed-teams").then().statusCode(200).body("$", empty());
        given().when().get("/api/organisations/nope/managed-teams").then().statusCode(200).body("$", empty());
    }

    // the managers of a team that is not named are not in the list of the teams
    @Test
    @TestSecurity(user = "bob", roles = "org-acme:org-admin")
    void theListOfTheTeamsShowsTheManagers() {
        given().when().put(MANAGER, "acme", "ops", erinId).then().statusCode(204);

        given().when().get("/api/organisations/acme/user-groups")
                .then().statusCode(200)
                .body("find { it.name == 'ops' }.managerIds", contains(erinId))
                .body("find { it.name == 'sales' }.managerIds", empty())
                .body("find { it.name == 'admin' }.managerIds", empty())
                .body("find { it.name == 'ops' }.managerIds", not(hasItem(paulId)));
    }
}
