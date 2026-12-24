package org.orgkeep.components.organisation.usergroup;

import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.ServiceAccountService;
import org.orgkeep.api.UserGroupService;
import org.orgkeep.api.exceptions.InvalidRequestException;
import org.orgkeep.api.exceptions.MemberNotFoundException;
import org.orgkeep.api.exceptions.OperationNotAllowedException;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.exceptions.UserGroupNotFoundException;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateServiceAccountRequest;
import org.orgkeep.api.model.CreateUserGroupRequest;
import org.orgkeep.api.model.Page;
import org.orgkeep.api.model.TeamMember;
import org.orgkeep.fixtures.TestRealm;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.mockito.InjectSpy;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.representations.idm.RoleRepresentation;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * The managers of a team with the real services against the Keycloak of Dev Services: what is written in Keycloak (the
 * role, its mappings), not who may call what (TeamManagersResourceTest).
 * <p>
 * Fixture: realm provisioned (login client and client of the API of Orgkeep), org acme with an owner (Olivia), members
 * Paul and Erin, a service account "batch", teams ops and sales. Paul is in ops. One realm for the whole class
 * (@BeforeAll); the fixture is rebuilt before every test and torn down after it.
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TeamManagersTest {
    private static final String ORG = "acme";
    private static final String ROLE = "team-manager:ops";

    @Inject RealmProvisioner realmProvisioner;
    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject UserGroupService userGroupService;
    @Inject ServiceAccountService serviceAccountService;
    @InjectSpy org.orgkeep.repository.keycloak.KeycloakClients clientsSpy;
    @Inject org.orgkeep.repository.keycloak.KeycloakOrgs orgs;

    private TestRealm testRealm;
    private String paulId;
    private String erinId;
    private String ownerId;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
    }

    @BeforeEach
    void setUpFixture() {
        String realm = testRealm.name();
        realmProvisioner.ensureDefaults(realm);
        orgService.create(realm, new CreateOrgRequest(ORG, Set.of(), "olivia@acme.test", null, "Olivia", "Owner"));
        ownerId = memberService.list(realm, ORG, "olivia", null, 0, 10).items().get(0).id();
        paulId = memberService.add(realm, ORG, new AddMemberRequest("paul@acme.test", "Paul", "Test")).id();
        erinId = memberService.add(realm, ORG, new AddMemberRequest("erin@acme.test", "Erin", "Test")).id();
        serviceAccountService.create(realm, ORG, new CreateServiceAccountRequest("batch", null, null));
        userGroupService.create(realm, ORG, new CreateUserGroupRequest("ops"));
        userGroupService.create(realm, ORG, new CreateUserGroupRequest("sales"));
        userGroupService.addMember(realm, ORG, "ops", paulId);
    }

    @AfterEach
    void cleanUp() {
        try {
            orgService.delete(testRealm.name(), ORG);
        } catch (OrgNotFoundException ignored) {
            // not created by this test
        }
        testRealm.resource().users().list(0, 1000)
                .forEach(user -> testRealm.resource().users().get(user.getId()).remove());
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    @Test
    void addManagerCreatesTheRoleOnceMapsItOnTheApiClientAndGrantsItDirectly() {
        userGroupService.addManager(testRealm.name(), ORG, "ops", erinId);

        RoleRepresentation role = orgClientRoles().stream().filter(r -> ROLE.equals(r.getName())).findFirst().orElseThrow();
        assertEquals("Manager of team ops", role.getDescription());
        assertFalse(Boolean.TRUE.equals(role.isComposite()), "no composite");
        assertEquals(Set.of(ROLE), directRolesOf(erinId).stream().filter(r -> r.startsWith("team-manager:")).collect(Collectors.toSet()));
        assertTrue(scopeRoles("orgkeep-api").contains(ROLE));
        // never on the login client: it would reach the tokens of the realm owner's apps
        assertFalse(scopeRoles(testRealm.name()).contains(ROLE));
        assertEquals(Set.of("org-owner", "org-admin", "org-user"), scopeRoles(testRealm.name()));
    }

    // the role is on the user, never on a group: a team member who is not a manager does not get it
    @Test
    void theRoleIsNeverOnAGroupNorOnTheOtherMembersOfTheTeam() {
        userGroupService.addManager(testRealm.name(), ORG, "ops", erinId);

        assertFalse(directRolesOf(paulId).contains(ROLE));
        String groupId = testRealm.resource().getGroupByPath("/acme/user-groups/ops").getId();
        var groupRoles = testRealm.resource().groups().group(groupId).roles().getAll().getClientMappings();
        assertTrue(groupRoles == null || groupRoles.isEmpty(), String.valueOf(groupRoles));
    }

    @Test
    void namingTwiceChangesNothing() {
        userGroupService.addManager(testRealm.name(), ORG, "ops", erinId);
        int roles = orgClientRoles().size();

        userGroupService.addManager(testRealm.name(), ORG, "ops", erinId);

        assertEquals(roles, orgClientRoles().size());
        assertEquals(Set.of(erinId), userGroupService.get(testRealm.name(), ORG, "ops").managerIds());
    }

    // a manager is a person member of the org, not necessarily of the team
    @Test
    void aManagerNeedsNotBeInTheTeam() {
        userGroupService.addManager(testRealm.name(), ORG, "ops", erinId);

        assertFalse(userGroupService.get(testRealm.name(), ORG, "ops").memberIds().contains(erinId));
    }

    @Test
    void removeManagerRevokesTheRoleAndKeepsIt() {
        userGroupService.addManager(testRealm.name(), ORG, "ops", erinId);

        userGroupService.removeManager(testRealm.name(), ORG, "ops", erinId);
        userGroupService.removeManager(testRealm.name(), ORG, "ops", erinId);

        assertFalse(directRolesOf(erinId).contains(ROLE));
        assertTrue(orgClientRoles().stream().anyMatch(r -> ROLE.equals(r.getName())));
        assertEquals(Set.of(), userGroupService.get(testRealm.name(), ORG, "ops").managerIds());
    }

    // removed from the Keycloak organisation outside Orgkeep: the role survives, and DELETE must still revoke it
    @Test
    void removeManagerRevokesTheRoleOfAUserRemovedFromTheOrgOutsideOrgkeep() {
        userGroupService.addManager(testRealm.name(), ORG, "ops", erinId);
        orgs.removeMember(testRealm.name(), orgs.getByName(testRealm.name(), ORG).getId(), erinId);
        assertTrue(directRolesOf(erinId).contains(ROLE));

        userGroupService.removeManager(testRealm.name(), ORG, "ops", erinId);

        assertFalse(directRolesOf(erinId).contains(ROLE));
    }

    // a role left by a team deleted in the console must not make its old holders managers of a new team of that name
    @Test
    void creatingATeamDropsALeftoverManagerRoleOfThatName() {
        userGroupService.addManager(testRealm.name(), ORG, "ops", erinId);
        String groupId = testRealm.resource().getGroupByPath("/" + ORG + "/user-groups/ops").getId();
        testRealm.resource().groups().group(groupId).remove();
        assertTrue(directRolesOf(erinId).contains(ROLE));

        userGroupService.create(testRealm.name(), ORG, new CreateUserGroupRequest("ops"));

        assertFalse(directRolesOf(erinId).contains(ROLE));
        assertEquals(Set.of(), userGroupService.get(testRealm.name(), ORG, "ops").managerIds());
    }

    @Test
    void stoppingToManageAsANonManagerOrANonMemberIsNotAnError() {
        // nobody ever managed sales: no role yet
        assertDoesNotThrow(() -> userGroupService.removeManager(testRealm.name(), ORG, "sales", erinId));
        assertDoesNotThrow(() -> userGroupService.removeManager(testRealm.name(), ORG, "ops", "00000000-0000-0000-0000-000000000000"));

        assertEquals(Set.of(), userGroupService.get(testRealm.name(), ORG, "sales").managerIds());
        assertEquals(Set.of(), userGroupService.get(testRealm.name(), ORG, "ops").managerIds());
    }

    @Test
    void theManagersOfOneTeamAreNotTheManagersOfAnother() {
        userGroupService.addManager(testRealm.name(), ORG, "ops", erinId);
        userGroupService.addManager(testRealm.name(), ORG, "sales", paulId);

        assertEquals(Set.of(erinId), userGroupService.get(testRealm.name(), ORG, "ops").managerIds());
        assertEquals(Set.of(paulId), userGroupService.get(testRealm.name(), ORG, "sales").managerIds());
        List<String> ids = userGroupService.list(testRealm.name(), ORG).stream()
                .filter(group -> group.name().equals("sales")).flatMap(group -> group.managerIds().stream()).toList();
        assertEquals(List.of(paulId), ids);
    }

    @Test
    void thePredefinedTeamsHaveNoManagerAndNoCallToKeycloakForThem() {
        assertThrows(OperationNotAllowedException.class, () -> userGroupService.addManager(testRealm.name(), ORG, "admin", erinId));
        assertThrows(OperationNotAllowedException.class, () -> userGroupService.addManager(testRealm.name(), ORG, "users", erinId));
        assertTrue(userGroupService.get(testRealm.name(), ORG, "admin").managerIds().isEmpty());
        verify(clientsSpy, never()).userIdsWithRoleIfExists(any(), any(), org.mockito.ArgumentMatchers.eq("team-manager:admin"));
    }

    @Test
    void addManagerRefusesAnUnknownTeamAServiceAccountAndAStranger() {
        String realm = testRealm.name();
        assertThrows(UserGroupNotFoundException.class, () -> userGroupService.addManager(realm, ORG, "nope", erinId));
        String batchUserId = testRealm.resource().users().search("service-account-org-acme.batch").get(0).getId();
        assertThrows(MemberNotFoundException.class, () -> userGroupService.addManager(realm, ORG, "ops", batchUserId));
        assertThrows(MemberNotFoundException.class, () -> userGroupService.addManager(realm, ORG, "ops", testRealm.createUser("stranger")));
        assertTrue(orgClientRoles().stream().noneMatch(r -> ROLE.equals(r.getName())), "no role left behind");
    }

    @Test
    void deletingTheTeamDeletesTheRoleAndItsMappings() {
        userGroupService.addManager(testRealm.name(), ORG, "ops", erinId);

        userGroupService.delete(testRealm.name(), ORG, "ops");

        assertTrue(orgClientRoles().stream().noneMatch(r -> ROLE.equals(r.getName())));
        assertFalse(directRolesOf(erinId).contains(ROLE));
        assertFalse(scopeRoles("orgkeep-api").contains(ROLE));
    }

    // deleting a team nobody manages has no role to delete
    @Test
    void deletingATeamWithoutManagerWorks() {
        userGroupService.delete(testRealm.name(), ORG, "sales");

        assertThrows(UserGroupNotFoundException.class, () -> userGroupService.get(testRealm.name(), ORG, "sales"));
    }

    @Test
    void removingTheMemberFromTheOrgRevokesTheirManagerRoles() {
        userGroupService.addManager(testRealm.name(), ORG, "ops", erinId);
        userGroupService.addManager(testRealm.name(), ORG, "sales", erinId);

        memberService.remove(testRealm.name(), ORG, erinId);

        assertTrue(directRolesOf(erinId).stream().noneMatch(role -> role.startsWith("team-manager:")));
        assertEquals(Set.of(), userGroupService.get(testRealm.name(), ORG, "ops").managerIds());
    }

    // --- members and candidates

    @Test
    void managersAreSortedByUsernameAndEmptyWithoutRoleOrForThePredefinedTeams() {
        assertEquals(List.of(), userGroupService.managers(testRealm.name(), ORG, "ops"));

        userGroupService.addManager(testRealm.name(), ORG, "ops", ownerId);
        userGroupService.addManager(testRealm.name(), ORG, "ops", erinId);

        assertEquals(List.of("erin@acme.test", "olivia@acme.test"),
                userGroupService.managers(testRealm.name(), ORG, "ops").stream().map(TeamMember::username).toList());
        assertEquals(List.of(), userGroupService.managers(testRealm.name(), ORG, "admin"));
        assertThrows(UserGroupNotFoundException.class, () -> userGroupService.managers(testRealm.name(), ORG, "nope"));
    }

    @Test
    void membersAreThePeopleOfTheTeamSortedByUsernameWithoutServiceAccounts() {
        userGroupService.addMember(testRealm.name(), ORG, "ops", erinId);
        userGroupService.addServiceAccount(testRealm.name(), ORG, "ops", "batch");

        List<TeamMember> members = userGroupService.members(testRealm.name(), ORG, "ops");

        assertEquals(List.of("erin@acme.test", "paul@acme.test"), members.stream().map(TeamMember::username).toList());
        assertEquals("Erin", members.get(0).firstName());
        assertTrue(members.get(0).enabled());
    }

    @Test
    void candidatesAreTheMatchingMembersOutsideTheTeamWithoutServiceAccounts() {
        // the service account is in no search result by username or email, and is dropped anyway; Paul is in the team
        Page<TeamMember> page = userGroupService.candidates(testRealm.name(), ORG, "ops", "acme.test", 0, 20);

        // Erin and the owner, sorted by username
        assertEquals(List.of("erin@acme.test", "olivia@acme.test"), page.items().stream().map(TeamMember::username).toList());
        assertEquals(2, page.total());
        assertTrue(page.items().stream().anyMatch(member -> member.id().equals(ownerId)), "an owner is found like anyone");
    }

    @Test
    void candidatesSliceTheSortedResultsAndKeepTheTotal() {
        Page<TeamMember> first = userGroupService.candidates(testRealm.name(), ORG, "ops", "acme.test", 0, 1);
        Page<TeamMember> second = userGroupService.candidates(testRealm.name(), ORG, "ops", "acme.test", 1, 1);
        Page<TeamMember> beyond = userGroupService.candidates(testRealm.name(), ORG, "ops", "acme.test", 2, 1);

        assertEquals(List.of("erin@acme.test"), first.items().stream().map(TeamMember::username).toList());
        assertEquals(List.of("olivia@acme.test"), second.items().stream().map(TeamMember::username).toList());
        assertTrue(beyond.items().isEmpty());
        assertEquals(2, first.total());
        assertEquals(2, beyond.total());
    }

    @Test
    void candidatesNeedASearchAndAKnownTeam() {
        String realm = testRealm.name();
        assertThrows(InvalidRequestException.class, () -> userGroupService.candidates(realm, ORG, "ops", null, 0, 20));
        assertThrows(InvalidRequestException.class, () -> userGroupService.candidates(realm, ORG, "ops", "  ", 0, 20));
        assertThrows(UserGroupNotFoundException.class, () -> userGroupService.candidates(realm, ORG, "nope", "paul", 0, 20));
    }

    // --- helpers

    private String orgClientUuid() {
        return testRealm.resource().clients().findByClientId("org-" + ORG).get(0).getId();
    }

    private List<RoleRepresentation> orgClientRoles() {
        return testRealm.resource().clients().get(orgClientUuid()).roles().list();
    }

    private Set<String> directRolesOf(String userId) {
        return testRealm.resource().users().get(userId).roles().clientLevel(orgClientUuid()).listAll().stream()
                .map(RoleRepresentation::getName).collect(Collectors.toSet());
    }

    /** The roles of the org client in the scope mappings of the client. */
    private Set<String> scopeRoles(String clientId) {
        String clientUuid = testRealm.resource().clients().findByClientId(clientId).get(0).getId();
        return testRealm.resource().clients().get(clientUuid).getScopeMappings().clientLevel(orgClientUuid()).listAll().stream()
                .map(RoleRepresentation::getName).collect(Collectors.toSet());
    }
}
