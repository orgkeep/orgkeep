package org.orgkeep.api;

import org.orgkeep.api.model.CreateUserGroupRequest;
import org.orgkeep.api.model.Page;
import org.orgkeep.api.model.TeamMember;
import org.orgkeep.api.model.UserGroup;

import java.util.List;

/**
 * User groups of an organisation (/{org}/user-groups/*), managed by its org admins: they create groups
 * and put members in them. Later, these groups (the teams) will give the products of the org to their members.
 */
public interface UserGroupService {

    /** @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name */
    List<UserGroup> list(String realm, String orgName);

    /**
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name
     * @throws org.orgkeep.api.exceptions.UserGroupAlreadyExistsException if the org has a group with this name
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress on the org or the group
     */
    UserGroup create(String realm, String orgName, CreateUserGroupRequest request);

    /**
     * Deletes the group: its members lose the products it granted.
     *
     * @throws org.orgkeep.api.exceptions.UserGroupNotFoundException if the org has no group with this name
     * @throws org.orgkeep.api.exceptions.OperationNotAllowedException for a predefined group (admin, users)
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress on the org or the group
     */
    void delete(String realm, String orgName, String groupName);

    /**
     * Puts a member of the organisation in the group. Idempotent.
     *
     * @throws org.orgkeep.api.exceptions.UserGroupNotFoundException if the org has no group with this name
     * @throws org.orgkeep.api.exceptions.MemberNotFoundException if the user is not a member of the organisation
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress on the org, the group or
     *         the user, after a short wait
     */
    void addMember(String realm, String orgName, String groupName, String userId);

    /**
     * Takes a member out of the group. Idempotent.
     *
     * @throws org.orgkeep.api.exceptions.UserGroupNotFoundException if the org has no group with this name
     * @throws org.orgkeep.api.exceptions.OperationNotAllowedException for the group users: every member stays in it
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress on the org, the group or
     *         the user, after a short wait
     */
    void removeMember(String realm, String orgName, String groupName, String userId);

    /**
     * Puts a service account of the organisation in the team. Idempotent. A team may hold people and service accounts.
     *
     * @throws org.orgkeep.api.exceptions.UserGroupNotFoundException if the org has no group with this name
     * @throws org.orgkeep.api.exceptions.OperationNotAllowedException for the groups admin and users: a service
     *         account holds no role of the organisation
     * @throws org.orgkeep.api.exceptions.ServiceAccountNotFoundException if the org has no such service account
     * @throws org.orgkeep.api.exceptions.InvalidRequestException if the name is not one
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress on the org, the group or
     *         the service account, after a short wait
     */
    void addServiceAccount(String realm, String orgName, String groupName, String serviceAccount);

    /** Takes a service account out of the team. Idempotent. Same errors as {@link #addServiceAccount}. */
    void removeServiceAccount(String realm, String orgName, String groupName, String serviceAccount);

    /**
     * One team, as {@link #list} shows it.
     *
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name
     * @throws org.orgkeep.api.exceptions.UserGroupNotFoundException if the org has no group with this name
     */
    UserGroup get(String realm, String orgName, String groupName);

    /**
     * Names a person member of the organisation manager of the team: they add members of the org to the team and
     * remove them, nothing else. Idempotent. The manager does not have to be in the team.
     *
     * @throws org.orgkeep.api.exceptions.UserGroupNotFoundException if the org has no group with this name
     * @throws org.orgkeep.api.exceptions.OperationNotAllowedException for the groups admin and users
     * @throws org.orgkeep.api.exceptions.MemberNotFoundException if the user is not a person member of the organisation
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress on the org, the team or the
     *         user, after a short wait
     */
    void addManager(String realm, String orgName, String groupName, String userId);

    /**
     * The user stops managing the team. Idempotent: nothing happens if they were not a manager, or not a member.
     * Same errors as {@link #addManager}, except for the member check.
     */
    void removeManager(String realm, String orgName, String groupName, String userId);

    /**
     * The managers of the team, sorted by username. Empty for admin and users, and for a team nobody ever managed.
     *
     * @throws org.orgkeep.api.exceptions.UserGroupNotFoundException if the org has no group with this name
     */
    List<TeamMember> managers(String realm, String orgName, String groupName);

    /**
     * The people in the team (service accounts left out), sorted by username.
     *
     * @throws org.orgkeep.api.exceptions.UserGroupNotFoundException if the org has no group with this name
     */
    List<TeamMember> members(String realm, String orgName, String groupName);

    /**
     * The person members of the organisation who match the search (username, email, first name) and are not in the
     * team, sorted by username.
     *
     * @throws org.orgkeep.api.exceptions.InvalidRequestException if the search is blank
     * @throws org.orgkeep.api.exceptions.UserGroupNotFoundException if the org has no group with this name
     */
    Page<TeamMember> candidates(String realm, String orgName, String groupName, String search, int first, int max);
}
