package org.orgkeep.components.organisation.usergroup;

import org.orgkeep.api.UserGroupService;
import org.orgkeep.api.exceptions.InvalidRequestException;
import org.orgkeep.api.exceptions.MemberNotFoundException;
import org.orgkeep.api.exceptions.OperationNotAllowedException;
import org.orgkeep.api.exceptions.UserGroupAlreadyExistsException;
import org.orgkeep.api.exceptions.UserGroupNotFoundException;
import org.orgkeep.api.model.CreateUserGroupRequest;
import org.orgkeep.api.model.OrgClients;
import org.orgkeep.api.model.OrgGroups;
import org.orgkeep.api.model.OrgkeepApiClient;
import org.orgkeep.api.model.Page;
import org.orgkeep.api.model.TeamManagerRoles;
import org.orgkeep.api.model.TeamMember;
import org.orgkeep.api.model.UserGroup;
import org.orgkeep.components.catalog.CatalogSetup;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockMode;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.ResourceLocks;
import org.orgkeep.components.organisation.usergroup.team.TeamMapper;
import org.orgkeep.components.organisation.member.Members;
import org.orgkeep.components.organisation.serviceaccount.ServiceAccounts;
import org.orgkeep.repository.keycloak.KeycloakClients;
import org.orgkeep.repository.keycloak.KeycloakGroups;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.OrganizationRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.ArrayList;

@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class UserGroupServiceImpl implements UserGroupService {
    private final KeycloakOrgs orgs;
    private final KeycloakGroups groups;
    private final CatalogSetup catalogSetup;
    private final UserGroupMapper userGroupMapper;
    private final TeamMapper teamMapper;
    private final ResourceLocks locks;
    private final ServiceAccounts serviceAccounts;
    private final KeycloakClients clients;

    /**
     * One call for the groups, then two per group: its members and its role mappings, and a third for the managers
     * of a team that is not predefined.
     */
    @Override
    public List<UserGroup> list(String realm, String orgName) {
        orgs.getByName(realm, orgName);
        Set<String> catalogs = catalogSetup.catalogScopeIds(realm).keySet();
        // read once: the members of the group of the service accounts, told from the people by id
        Set<String> serviceAccountIds = serviceAccounts.userIds(realm, orgName);
        String orgClientUuid = clients.findUuid(realm, OrgClients.clientId(orgName)).orElse(null);
        return groups.children(realm, userGroupsId(realm, orgName)).stream()
                .sorted(Comparator.comparing(GroupRepresentation::getName))
                .map(group -> toUserGroup(realm, orgName, group, catalogs, serviceAccountIds, orgClientUuid))
                .toList();
    }

    @Override
    public UserGroup get(String realm, String orgName, String groupName) {
        orgs.getByName(realm, orgName);
        // the id first: it checks the name, and a group deleted meanwhile answers 404 below as well
        groupId(realm, orgName, groupName);
        GroupRepresentation group = groups.find(realm, OrgGroups.userGroup(orgName, groupName))
                .orElseThrow(() -> new UserGroupNotFoundException(orgName, groupName));
        return toUserGroup(realm, orgName, group, catalogSetup.catalogScopeIds(realm).keySet(),
                serviceAccounts.userIds(realm, orgName), clients.findUuid(realm, OrgClients.clientId(orgName)).orElse(null));
    }

    private UserGroup toUserGroup(String realm, String orgName, GroupRepresentation group, Set<String> catalogs,
                                  Set<String> serviceAccountIds, String orgClientUuid) {
        Map<String, List<String>> attributes = group.getAttributes() == null ? Map.of() : group.getAttributes();
        Map<String, Set<String>> clientRoles = groups.clientRoles(realm, group.getId());
        Set<String> memberIds = new TreeSet<>();
        List<String> serviceAccountNames = new ArrayList<>();
        for (UserRepresentation member : groups.members(realm, group.getId())) {
            if (!serviceAccountIds.contains(member.getId())) {
                memberIds.add(member.getId());
            } else {
                String name = ServiceAccounts.nameOfUser(orgName, member);
                if (name != null) {
                    serviceAccountNames.add(name);
                }
            }
        }
        serviceAccountNames.sort(Comparator.naturalOrder());
        // admin and users have no manager: no call for them. A team nobody manages has no role yet: empty
        Set<String> managerIds = OrgGroups.isPredefined(group.getName()) || orgClientUuid == null ? Set.of()
                : new TreeSet<>(clients.userIdsWithRoleIfExists(realm, orgClientUuid, TeamManagerRoles.roleName(group.getName())));
        return userGroupMapper.toUserGroup(group, memberIds, serviceAccountNames, managerIds,
                teamMapper.toTeamProducts(attributes, clientRoles),
                teamMapper.toTeamCatalogRoles(attributes, clientRoles, catalogs));
    }

    @Override
    public UserGroup create(String realm, String orgName, CreateUserGroupRequest request) {
        // a short write: ORG shared (refused while the org is being disabled or deleted), the team exclusively (two
        // creations of the same name do not both pass the check below)
        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, orgName, LockMode.SHARED),
                LockRequest.team(realm, orgName, request.name(), LockMode.EXCLUSIVE))) {
            orgs.getByName(realm, orgName);
            if (groups.findId(realm, OrgGroups.userGroup(orgName, request.name())).isPresent()) {
                throw new UserGroupAlreadyExistsException(orgName, request.name());
            }

            // a role left by a team of this name deleted in the console would make its old holders managers of the new one
            clients.findUuid(realm, OrgClients.clientId(orgName))
                    .ifPresent(uuid -> clients.deleteRoleIfExists(realm, uuid, TeamManagerRoles.roleName(request.name())));

            String groupId = groups.createChild(realm, OrgGroups.userGroup(orgName, request.name()),
                    userGroupsId(realm, orgName), request.name());
            log.info("User group '{}' created in organisation '{}' of realm '{}'", request.name(), orgName, realm);
            // a new group grants nothing and has no member
            return new UserGroup(groupId, request.name(), false, Set.of(), List.of(), Set.of(), List.of(), List.of());
        }
    }

    @Override
    public void delete(String realm, String orgName, String groupName) {
        // the team exclusively: no write on its attributes or members runs while it is deleted
        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, orgName, LockMode.SHARED),
                LockRequest.team(realm, orgName, groupName, LockMode.EXCLUSIVE))) {
            orgs.getByName(realm, orgName);
            if (OrgGroups.isPredefined(groupName)) {
                throw new OperationNotAllowedException(
                        "The user group '%s' comes with the organisation and cannot be deleted".formatted(groupName));
            }
            String groupId = groupId(realm, orgName, groupName);
            // the manager role first: if the call fails between the two, the same call finds the role gone and
            // deletes the group. Keycloak removes the mappings of the role with it
            clients.findUuid(realm, OrgClients.clientId(orgName))
                    .ifPresent(uuid -> clients.deleteRoleIfExists(realm, uuid, TeamManagerRoles.roleName(groupName)));
            groups.delete(realm, OrgGroups.userGroup(orgName, groupName), groupId);
            log.info("User group '{}' deleted from organisation '{}' of realm '{}'", groupName, orgName, realm);
        }
    }

    @Override
    public void addMember(String realm, String orgName, String groupName, String userId) {
        // ORG shared (refused while the org is being disabled or deleted), the team shared (its attributes are not
        // written meanwhile), the user exclusively (a user being removed from the org must not join a team of it)
        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, orgName, LockMode.SHARED),
                LockRequest.team(realm, orgName, groupName, LockMode.SHARED),
                LockRequest.userById(realm, userId, LockMode.EXCLUSIVE))) {
            OrganizationRepresentation org = orgs.getByName(realm, orgName);
            String groupId = groupId(realm, orgName, groupName);
            // a group of the org only takes members of the org: the products it grants are those of the org
            // not a service account either: they are members of the Keycloak organisation too, and never in a team
            // through this endpoint
            if (!orgs.isMember(realm, org.getId(), userId) || serviceAccounts.isServiceAccountUser(realm, orgName, userId)) {
                throw new MemberNotFoundException(orgName, userId);
            }

            // joining a group the user is already in changes nothing in Keycloak
            groups.join(realm, userId, groupId);
        }
    }

    @Override
    public void removeMember(String realm, String orgName, String groupName, String userId) {
        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, orgName, LockMode.SHARED),
                LockRequest.team(realm, orgName, groupName, LockMode.SHARED),
                LockRequest.userById(realm, userId, LockMode.EXCLUSIVE))) {
            orgs.getByName(realm, orgName);
            if (OrgGroups.USERS_GROUP.equals(groupName)) {
                // the group users gives org-user: leaving it would leave a member without any role in the org
                throw new OperationNotAllowedException(
                        "Every member stays in the user group '%s': remove the member from the organisation instead"
                                .formatted(groupName));
            }
            String groupId = groupId(realm, orgName, groupName);

            // leaving a group the user is not in changes nothing in Keycloak
            groups.leave(realm, userId, groupId);
        }
    }

    /**
     * Cheap checks first, without a lock (the org, a predefined team, the team, the person), then ORG shared, the team
     * shared and the user exclusive, like {@link #addMember}: a user being removed from the org must not get the role
     * afterwards (the removal revokes it). Under the locks the team and the membership are read again, then three
     * steps that each converge, so the same call repeated finishes the work: the role is created, mapped in the
     * scope of the client of the API of Orgkeep (never in the login client's), granted directly to the user.
     */
    @Override
    public void addManager(String realm, String orgName, String groupName, String userId) {
        OrganizationRepresentation org = orgs.getByName(realm, orgName);
        refusePredefined(groupName);
        groupId(realm, orgName, groupName);
        if (!Members.isPerson(orgs, serviceAccounts, realm, org, userId)) {
            throw new MemberNotFoundException(orgName, userId);
        }
        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, orgName, LockMode.SHARED),
                LockRequest.team(realm, orgName, groupName, LockMode.SHARED),
                LockRequest.userById(realm, userId, LockMode.EXCLUSIVE))) {
            OrganizationRepresentation lockedOrg = orgs.getByName(realm, orgName);
            groupId(realm, orgName, groupName);
            if (!Members.isPerson(orgs, serviceAccounts, realm, lockedOrg, userId)) {
                throw new MemberNotFoundException(orgName, userId);
            }
            String orgClientUuid = orgClientUuid(realm, orgName);
            String roleName = TeamManagerRoles.roleName(groupName);
            // false if the role exists: idempotent
            clients.createRole(realm, orgClientUuid, new RoleRepresentation(roleName, "Manager of team " + groupName, false));
            clients.findUuid(realm, OrgkeepApiClient.CLIENT_ID).ifPresent(apiClientUuid ->
                    clients.addClientRolesToScope(realm, apiClientUuid, orgClientUuid, List.of(roleName)));
            clients.grantToUser(realm, orgClientUuid, userId, roleName);
            log.info("User '{}' now manages team '{}' of organisation '{}' in realm '{}'", userId, groupName, orgName, realm);
        }
    }

    /**
     * Same checks and locks as {@link #addManager}. The role is always revoked, whether or not the user is still a
     * member (one removed from the Keycloak organisation outside Orgkeep keeps the role); an unknown user holds
     * nothing and is not an error.
     */
    @Override
    public void removeManager(String realm, String orgName, String groupName, String userId) {
        orgs.getByName(realm, orgName);
        refusePredefined(groupName);
        groupId(realm, orgName, groupName);
        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, orgName, LockMode.SHARED),
                LockRequest.team(realm, orgName, groupName, LockMode.SHARED),
                LockRequest.userById(realm, userId, LockMode.EXCLUSIVE))) {
            orgs.getByName(realm, orgName);
            groupId(realm, orgName, groupName);
            // the role itself stays until the team is deleted
            if (clients.revokeFromUserIfUserExists(realm, orgClientUuid(realm, orgName), userId,
                    TeamManagerRoles.roleName(groupName))) {
                log.info("User '{}' no longer manages team '{}' of organisation '{}' in realm '{}'",
                        userId, groupName, orgName, realm);
            }
        }
    }

    @Override
    public List<TeamMember> managers(String realm, String orgName, String groupName) {
        orgs.getByName(realm, orgName);
        groupId(realm, orgName, groupName);
        if (OrgGroups.isPredefined(groupName)) {
            return List.of();
        }
        return clients.findUuid(realm, OrgClients.clientId(orgName))
                .map(uuid -> clients.listUsersWithRoleFullIfExists(realm, uuid, TeamManagerRoles.roleName(groupName)))
                .orElse(List.of()).stream()
                .map(userGroupMapper::toTeamMember)
                .sorted(Comparator.comparing(TeamMember::username))
                .toList();
    }

    @Override
    public List<TeamMember> members(String realm, String orgName, String groupName) {
        orgs.getByName(realm, orgName);
        String groupId = groupId(realm, orgName, groupName);
        Set<String> serviceAccountIds = serviceAccounts.userIds(realm, orgName);
        return groups.membersFull(realm, groupId).stream()
                .filter(member -> !serviceAccountIds.contains(member.getId()))
                .map(userGroupMapper::toTeamMember)
                .sorted(Comparator.comparing(TeamMember::username))
                .toList();
    }

    /**
     * The search runs in Keycloak (username, email, first name), every matching page, like the member list. The
     * results of a search are small, so they are filtered and sliced here. Owners are members like the others.
     */
    @Override
    public Page<TeamMember> candidates(String realm, String orgName, String groupName, String search, int first, int max) {
        OrganizationRepresentation org = orgs.getByName(realm, orgName);
        String groupId = groupId(realm, orgName, groupName);
        if (search == null || search.isBlank()) {
            throw new InvalidRequestException("search is required");
        }
        Set<String> excluded = new HashSet<>(serviceAccounts.userIds(realm, orgName));
        excluded.addAll(groups.memberIds(realm, groupId));
        List<TeamMember> candidates = orgs.searchMembers(realm, org.getId(), search).stream()
                .filter(member -> !excluded.contains(member.getId()))
                .map(userGroupMapper::toTeamMember)
                .sorted(Comparator.comparing(TeamMember::username))
                .toList();
        return new Page<>(candidates.stream().skip(first).limit(max).toList(), candidates.size());
    }

    /** admin gives org-admin and users gives org-user: a manager there would be an escalation. */
    private static void refusePredefined(String groupName) {
        if (OrgGroups.isPredefined(groupName)) {
            throw new OperationNotAllowedException(
                    "The user group '%s' comes with the organisation and has no manager".formatted(groupName));
        }
    }

    private String orgClientUuid(String realm, String orgName) {
        return clients.findUuid(realm, OrgClients.clientId(orgName))
                .orElseThrow(() -> new IllegalStateException(
                        "Organisation '%s' has no client %s".formatted(orgName, OrgClients.clientId(orgName))));
    }

    /**
     * A short write, like {@link #addMember}: ORG shared, the team shared, the user of the service account exclusive.
     * The checks without a lock come first, in this order: the org, the team (404), a predefined team (409: admin
     * gives org-admin and users gives org-user, a service account never holds an org role), the service account (400,
     * 404). Then, under the locks, the service account is resolved again (a delete may have passed). A team may hold
     * both people and service accounts: the pools of a team are shared, see service-accounts.md.
     */
    @Override
    public void addServiceAccount(String realm, String orgName, String groupName, String name) {
        changeServiceAccountMembership(realm, orgName, groupName, name, true);
    }

    @Override
    public void removeServiceAccount(String realm, String orgName, String groupName, String name) {
        changeServiceAccountMembership(realm, orgName, groupName, name, false);
    }

    private void changeServiceAccountMembership(String realm, String orgName, String groupName, String name, boolean join) {
        orgs.getByName(realm, orgName);
        String groupId = groupId(realm, orgName, groupName);
        if (OrgGroups.isPredefined(groupName)) {
            throw new OperationNotAllowedException(
                    "A service account cannot be in the user group '%s': it holds no role of the organisation"
                            .formatted(groupName));
        }
        ServiceAccounts.Resolved first = serviceAccounts.resolve(realm, orgName, name);
        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, orgName, LockMode.SHARED),
                LockRequest.team(realm, orgName, groupName, LockMode.SHARED),
                LockRequest.userById(realm, first.user().getId(), LockMode.EXCLUSIVE))) {
            ServiceAccounts.Resolved resolved = serviceAccounts.resolve(realm, orgName, name);
            // the team may have been deleted meanwhile
            String currentGroupId = groupId(realm, orgName, groupName);
            if (join) {
                groups.join(realm, resolved.user().getId(), currentGroupId);
            } else {
                groups.leave(realm, resolved.user().getId(), currentGroupId);
            }
        }
        log.debug("Service account '{}' {} team '{}' of organisation '{}' in realm '{}'", name,
                join ? "joined" : "left", groupName, orgName, realm);
    }

    /** The parent group /{org}/user-groups, created with the organisation. */
    private String userGroupsId(String realm, String orgName) {
        return groups.findId(realm, OrgGroups.userGroups(orgName))
                .orElseThrow(() -> new IllegalStateException(
                        "Organisation '%s' has no group %s".formatted(orgName, OrgGroups.userGroups(orgName))));
    }

    /** The org must exist, checked by the caller: an unknown org answers "unknown org", not "unknown group". */
    private String groupId(String realm, String orgName, String groupName) {
        if (!OrgGroups.isUserGroupName(groupName)) {
            throw new UserGroupNotFoundException(orgName, groupName);
        }
        return groups.findId(realm, OrgGroups.userGroup(orgName, groupName))
                .orElseThrow(() -> new UserGroupNotFoundException(orgName, groupName));
    }
}
