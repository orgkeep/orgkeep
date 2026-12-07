package org.orgkeep.components.organisation;

import org.orgkeep.api.OrgService;
import org.orgkeep.api.events.UserCreated;
import org.orgkeep.api.exceptions.ClientAlreadyExistsException;
import org.orgkeep.api.exceptions.OrgAlreadyExistsException;
import org.orgkeep.api.model.AccountIds;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateOrgResponse;
import org.orgkeep.api.model.OrgClients;
import org.orgkeep.api.model.OrgkeepApiClient;
import org.orgkeep.api.model.OrgDetails;
import org.orgkeep.api.model.OrgGroups;
import org.orgkeep.api.model.OrgMember;
import org.orgkeep.api.model.OrgRole;
import org.orgkeep.api.model.OrgSummary;
import org.orgkeep.api.model.Page;
import org.orgkeep.api.model.CatalogRoles;
import org.orgkeep.api.model.Suspensions;
import org.orgkeep.api.model.TwoFactor;
import org.orgkeep.api.exceptions.InvalidRequestException;
import org.orgkeep.components.catalog.CatalogSetup;
import org.orgkeep.components.catalog.product.AssignedProducts;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockMode;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.ResourceLocks;
import org.orgkeep.components.organisation.attribute.IntegratorAttributes;
import org.orgkeep.components.organisation.attribute.OrgAttributeFilter;
import org.orgkeep.repository.keycloak.KeycloakClients;
import org.orgkeep.repository.keycloak.KeycloakGroups;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import org.orgkeep.repository.keycloak.KeycloakRealms;
import org.orgkeep.repository.keycloak.KeycloakUsers;
import org.orgkeep.components.organisation.member.DisabledMembers;
import org.orgkeep.components.organisation.member.MemberEligibility;
import org.orgkeep.components.organisation.member.MemberMapper;
import org.orgkeep.components.organisation.seats.SeatLimits;
import org.orgkeep.components.organisation.serviceaccount.ServiceAccounts;
import org.orgkeep.components.organisation.suspension.SuspensionAttributes;
import io.vertx.core.eventbus.EventBus;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.MemberRepresentation;
import org.keycloak.representations.idm.OrganizationRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class OrgServiceImpl implements OrgService {
    private final KeycloakOrgs orgs;
    private final KeycloakClients clients;
    private final KeycloakGroups groups;
    private final KeycloakUsers users;
    private final KeycloakRealms realms;
    private final MemberEligibility eligibility;
    private final ResourceLocks locks;
    private final CatalogSetup catalogSetup;
    private final EventBus eventBus;
    private final OrgMapper orgMapper;
    private final MemberMapper memberMapper;
    private final ServiceAccounts serviceAccounts;

    /**
     * Creates the Keycloak organisation, a client "org-{name}" holding the org roles,
     * the org group tree (see {@link OrgGroups}), and, if an owner email is given,
     * makes that user a member with the org-owner role.
     */
    @Override
    public CreateOrgResponse create(String realm, CreateOrgRequest request) {
        // a short write: waits a little for a change in progress on an org of this name (a creation of the same name,
        // a deletion), then answers 409. Held for the whole creation, owner included
        // The owner is locked by email too (and by id below if the user exists), like an add of a member: the same email
        // cannot become the owner of this org and a member of another one at the same time
        List<LockRequest> requests = new ArrayList<>();
        requests.add(LockRequest.org(realm, request.name(), LockMode.EXCLUSIVE));
        if (request.ownerEmail() != null) {
            requests.add(LockRequest.userByEmail(realm, request.ownerEmail(), LockMode.EXCLUSIVE));
        }
        try (HeldLocks held = locks.acquire(requests.toArray(LockRequest[]::new))) {
            return createLocked(realm, request, held);
        }
    }

    private CreateOrgResponse createLocked(String realm, CreateOrgRequest request, HeldLocks held) {
        // checked before anything is created: an existing user may be privileged or already belong to another org.
        // A member of an org with this very name is not refused there: the org already exists, reported below as such
        if (request.ownerEmail() != null) {
            users.findIdByEmail(realm, request.ownerEmail()).ifPresent(userId -> {
                held.add(LockRequest.userById(realm, userId, LockMode.EXCLUSIVE));
                eligibility.checkReusable(realm, request.name(), userId, request.ownerEmail());
            });
        }

        String orgId = orgs.create(realm, orgMapper.toOrgRepresentation(request))
                .orElseThrow(() -> new OrgAlreadyExistsException(realm, request.name()));
        String clientUuid = null;
        String groupId = null;
        String ownerId = null;
        try {
            clientUuid = createOrgClient(realm, request);
            groupId = createOrgGroups(realm, request.name(), clientUuid);
            if (request.ownerEmail() != null) {
                ownerId = assignOwner(realm, orgId, clientUuid, request);
            }
            // the last step, once the Keycloak Organization and /{org} exist: the toggle of "all organisations"
            // writes its attribute before listing the orgs, so this org is either listed by it or reads "true" here
            imposeTwoFactorIfOnForAll(realm, groupId);
        } catch (RuntimeException e) {
            // admin API calls are not transactional: undo the org, its client and its groups so that a retry starts clean.
            // A newly created owner user is kept, a retry will simply reuse it.
            log.warn("Provisioning of organisation '{}' in realm '{}' failed, rolling back", request.name(), realm);
            rollback(realm, request.name(), orgId, clientUuid, groupId, e);
            throw e;
        }

        log.info("Organisation '{}' created in realm '{}'", request.name(), realm);
        return new CreateOrgResponse(orgId, request.name(), request.emailDomains(),
                OrgClients.clientId(request.name()), clientUuid, groupId, ownerId);
    }

    /**
     * One search call (briefRepresentation=false: the assigned-products attribute of each organisation comes with
     * it), one count call for the total, then about five calls per organisation in toSummary (owners, member
     * count and service accounts): the admin API has no way to fetch them for several orgs at once. Acceptable
     * for a page of at most 100 orgs.
     * <p>
     * attribute (OrgAttributeFilter.parse, 400 on a malformed pair, an invalid key or value, or the same key
     * twice) and search are exclusive (400): combined, Keycloak would silently drop search. Without catalog or
     * product, the pairs become one q= query (quoted, AND), passed to KeycloakOrgs.search / count. With catalog
     * or product, the pairs are matched in memory on the already-filtered set of organisations, before the page.
     */
    @Override
    public Page<OrgSummary> list(String realm, String search, String catalog, String product,
                                  List<String> attributes, int first, int max) {
        Map<String, String> attributePairs = attributes == null || attributes.isEmpty()
                ? Map.of() : OrgAttributeFilter.parse(attributes);
        if (!attributePairs.isEmpty() && !isBlank(search)) {
            throw new InvalidRequestException("The 'attribute' parameter cannot be combined with 'search'");
        }
        if (isBlank(catalog) && isBlank(product)) {
            if (attributePairs.isEmpty()) {
                List<OrgSummary> items = orgs.search(realm, search, null, first, max, false).stream()
                        .map(org -> toSummary(realm, org))
                        .toList();
                return new Page<>(items, orgs.count(realm, search, null));
            }
            String q = OrgAttributeFilter.toQuery(attributePairs);
            List<OrgSummary> items = orgs.search(realm, null, q, first, max, false).stream()
                    .map(org -> toSummary(realm, org))
                    .toList();
            return new Page<>(items, orgs.count(realm, null, q));
        }
        // Keycloak cannot search organisations by group: the names come from the assignment groups, the source of
        // truth for this filter, then the search and the page are applied here, on the names sorted like the
        // Keycloak search does. The total is the size of this filtered set, before the page
        List<String> matching = orgNamesWithAssignment(realm, catalog, product).stream()
                .filter(name -> search == null || name.contains(search.toLowerCase()))
                .sorted()
                .toList();
        if (!attributePairs.isEmpty()) {
            matching = matching.stream()
                    .filter(name -> orgs.findByName(realm, name)
                            .map(org -> matchesAttributes(org, attributePairs))
                            .orElse(false))
                    .toList();
        }
        List<OrgSummary> items = matching.stream()
                .skip(first)
                .limit(max)
                .map(name -> orgs.findByName(realm, name))
                // a product group left behind by an org deleted outside of Orgkeep
                .flatMap(Optional::stream)
                .map(org -> toSummary(realm, org))
                .toList();
        return new Page<>(items, matching.size());
    }

    private static boolean matchesAttributes(OrganizationRepresentation org, Map<String, String> pairs) {
        Map<String, String> current = IntegratorAttributes.of(org);
        return pairs.entrySet().stream().allMatch(pair -> pair.getValue().equals(current.get(pair.getKey())));
    }

    /** Names of the organisations matching the search, one call, no total: for a picker. */
    @Override
    public List<String> names(String realm, String search, int max) {
        return orgs.search(realm, search, null, 0, max, true).stream()
                .map(OrganizationRepresentation::getName)
                .toList();
    }

    /**
     * The orgs whose assignment group /{org}/catalogs/{catalog}/{product} holds the product role.
     * Either filter may be absent: every catalog, or every product of the catalog. An unknown one matches nothing.
     */
    private Set<String> orgNamesWithAssignment(String realm, String catalog, String product) {
        Set<String> catalogNames = isBlank(catalog) ? catalogSetup.catalogScopeIds(realm).keySet() : Set.of(catalog);
        Set<String> names = new HashSet<>();
        for (String catalogName : catalogNames) {
            Optional<String> catalogUuid = clients.findUuid(realm, catalogName);
            if (catalogUuid.isEmpty()) {
                continue;
            }
            List<String> products = clients.listRoles(realm, catalogUuid.get()).stream()
                    .filter(role -> CatalogRoles.TYPE_PRODUCT.equals(CatalogRoles.typeOf(role.getAttributes())))
                    .map(RoleRepresentation::getName)
                    .filter(name -> isBlank(product) || name.equals(product))
                    .toList();
            for (String productName : products) {
                clients.groupPathsWithRole(realm, catalogUuid.get(), productName).stream()
                        .map(path -> OrgGroups.orgOfAssignment(path, catalogName, productName))
                        .filter(Objects::nonNull)
                        .forEach(names::add);
            }
        }
        return names;
    }

    /**
     * About five calls: owners (the org client id, then the users holding org-owner directly, 2 calls), member
     * count and service accounts (the Keycloak count, then the service-account group id and its members, 3
     * calls, the price of a count that agrees with the member list, which leaves out the members of that group).
     * The products come from the assigned-products attribute already on the representation (the search reads it
     * with briefRepresentation=false): no call.
     */
    private OrgSummary toSummary(String realm, OrganizationRepresentation org) {
        // the client is looked up rather than assumed: an org created outside Orgkeep has none
        List<OrgMember> owners = clients.findUuid(realm, OrgClients.clientId(org.getName()))
                .map(clientUuid -> owners(realm, clientUuid))
                .orElse(List.of());
        List<String> products = AssignedProducts.of(org).stream().sorted().toList();
        long memberCount = serviceAccounts.peopleCount(realm, org.getName(), orgs.memberCount(realm, org.getId()));
        return orgMapper.toOrgSummary(org, owners, memberCount, products,
                SeatLimits.maxMembers(org).orElse(null), SeatLimits.maxServiceAccounts(org).orElse(null));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    @Override
    public OrgDetails get(String realm, String orgName) {
        OrganizationRepresentation org = orgs.getByName(realm, orgName);
        String clientId = OrgClients.clientId(orgName);

        // client and group are looked up rather than assumed: an org created outside Orgkeep has neither
        String clientUuid = clients.findUuid(realm, clientId).orElse(null);
        List<OrgMember> owners = clientUuid == null ? List.of() : owners(realm, clientUuid);
        String groupId = groups.findId(realm, OrgGroups.root(orgName)).orElse(null);

        return new OrgDetails(org.getId(), org.getName(), orgMapper.toDomainNames(org.getDomains()), org.isEnabled(),
                clientId, clientUuid, groupId, owners,
                SeatLimits.maxMembers(org).orElse(null), SeatLimits.maxServiceAccounts(org).orElse(null));
    }

    /**
     * Users holding org-owner directly on the org client, sorted by username. Full representation: a suspended
     * owner's suspension must show in OrgDetails.owners, consistent with the brief-read limit documented on
     * listUsersWithRole.
     */
    private List<OrgMember> owners(String realm, String clientUuid) {
        return clients.listUsersWithRoleFull(realm, clientUuid, OrgRole.ORG_OWNER.getRoleName()).stream()
                .map(user -> memberMapper.toOrgMember(user, OrgRole.ORG_OWNER))
                .sorted(Comparator.comparing(OrgMember::username))
                .toList();
    }

    /**
     * The organisation is always marked first, its members follow. If a call fails half way, the org is disabled with
     * some members still enabled, or enabled with some members still disabled; a new call with the same value
     * finishes the job.
     * <p>
     * A heavy operation: the organisation is locked exclusively with a single immediate try, within this instance (see
     * ResourceLocks). A change in progress on it (another enable or disable, an add, a deletion) gives a 409 at once
     * instead of a wait: each call reads the org and writes it back whole, two of them at the same time would
     * overwrite each other.
     */
    @Override
    public OrgDetails setEnabled(String realm, String orgName, boolean enabled) {
        try (HeldLocks ignored = locks.tryAcquire(LockRequest.org(realm, orgName, LockMode.EXCLUSIVE))) {
            if (enabled) {
                enable(realm, orgName);
            } else {
                disable(realm, orgName);
            }
        }
        return get(realm, orgName);
    }

    /**
     * Keycloak 26 lets the members of a disabled organisation log in, with their roles: they are disabled one by one.
     * <p>
     * The org is marked disabled <b>before</b> its members are read: a member added at the same time is either read
     * here, or added after this read and then refused by OrgMemberServiceImpl.add, which checks the org again once the
     * user is a member (MemberEligibility.afterJoin).
     * <p>
     * No early return when the org is already disabled: a call that failed half way left members enabled, the next one
     * disables them. On a fully disabled org, the only enabled members left are the privileged ones: nothing changes.
     */
    private void disable(String realm, String orgName) {
        OrganizationRepresentation org = orgs.getByName(realm, orgName);
        if (org.isEnabled()) {
            org.setEnabled(false);
            orgs.update(realm, org);
        }

        // the service accounts are members of the Keycloak organisation: they come through the same loop, the same
        // list and the same recovery as the people. One disabled by its admin is not listed and stays disabled when the
        // org is enabled again
        List<MemberRepresentation> toDisable = membersToDisable(realm, org);
        List<String> ids = toDisable.stream().map(MemberRepresentation::getId).toList();
        // recorded before they are disabled: after a failure half way, each user already disabled is listed and is
        // enabled again with the org. A listed user not disabled yet is simply enabled again, as it was
        addDisabledMembers(realm, orgName, ids);
        for (MemberRepresentation member : toDisable) {
            // a member suspended by the realm owner, already off: no write on enabled, the logout is harmless either way
            if (Boolean.TRUE.equals(member.isEnabled())) {
                users.setEnabled(realm, member.getId(), false);
            }
            // the refresh tokens stop working; an access token already issued lives until it expires
            users.logout(realm, member.getId());
        }
        log.info("Organisation '{}' disabled in realm '{}' ({} member(s) and service account(s) disabled)",
                orgName, realm, ids.size());
    }

    /**
     * The members of the org to list and disable (its service accounts too): the enabled ones, plus those
     * suspended by the realm owner whose organisation's choice is still "enabled" (see AccountSuspensionService;
     * they are already disabled, only listed so a later lift restores them once the org is enabled again).
     * Privileged members are left out (see MemberEligibility): a privileged member cannot join an org through
     * Orgkeep, but may have been added before, in the console, or got its role afterwards, and disabling it could
     * lock the realm owner out. A member already disabled for another reason is left out, and stays disabled when
     * the org is enabled again.
     */
    private List<MemberRepresentation> membersToDisable(String realm, OrganizationRepresentation org) {
        List<MemberRepresentation> candidates = orgs.members(realm, org.getId()).stream()
                .filter(member -> Boolean.TRUE.equals(member.isEnabled()) || suspendedWithOrgChoiceEnabled(member))
                .toList();
        Set<String> privileged = eligibility.privilegedAmong(realm,
                candidates.stream().map(MemberRepresentation::getId).toList());

        List<MemberRepresentation> toDisable = new ArrayList<>();
        for (MemberRepresentation member : candidates) {
            if (privileged.contains(member.getId())) {
                log.warn("User {} is privileged: left enabled with the disabled organisation '{}' in realm '{}'",
                        member.getEmail(), org.getName(), realm);
                continue;
            }
            toDisable.add(member);
        }
        return toDisable;
    }

    private static boolean suspendedWithOrgChoiceEnabled(MemberRepresentation member) {
        return SuspensionAttributes.of(member)
                .map(found -> found.orgChoice() == SuspensionAttributes.OrgChoice.ENABLED)
                .orElse(false);
    }

    /**
     * The org is marked enabled <b>before</b> its members are enabled again: after a failure half way, some members
     * of an enabled org are still disabled, never the reverse (enabled members in a disabled org). The list of the
     * disabled members is kept until they are all enabled again: the next call finishes the job, even if the org is
     * already enabled.
     * <p>
     * The org is read again before the list is dropped. A disable from another instance of the core (the lock does not
     * reach it) may have run in between: it found these members still disabled, so it did not list them again, and
     * this call has just enabled them. Then the list is kept and the disable steps run again.
     */
    private void enable(String realm, String orgName) {
        OrganizationRepresentation org = orgs.getByName(realm, orgName);
        List<String> disabled = DisabledMembers.of(org);
        if (org.isEnabled() && disabled.isEmpty()) {
            return;
        }
        if (!org.isEnabled()) {
            org.setEnabled(true);
            orgs.update(realm, org);
        }

        int enabledAgain = 0;
        for (String userId : disabled) {
            // a user deleted in the meantime is skipped; one suspended by the realm owner is not enabled (see
            // AccountSuspensionService): the id leaves the list like every other, as today, and a later lift
            // enables it only if the org's choice is "enabled"
            Optional<UserRepresentation> user = users.find(realm, userId);
            if (user.isPresent() && SuspensionAttributes.of(user.get()).isEmpty()) {
                users.setEnabled(realm, userId, true);
                enabledAgain++;
            }
        }

        OrganizationRepresentation current = orgs.getByName(realm, orgName);
        if (!current.isEnabled()) {
            log.warn("Organisation '{}' in realm '{}' was disabled again while it was being enabled: its members are "
                    + "disabled again", orgName, realm);
            disable(realm, orgName);
            return;
        }
        if (DisabledMembers.remove(current, disabled)) {
            orgs.update(realm, current);
        }
        log.info("Organisation '{}' enabled in realm '{}' ({} member(s) enabled again)", orgName, realm, enabledAgain);
    }

    /**
     * Adds these users to the list kept on the org, which may already list members disabled by an earlier call.
     * The org is read again rather than reused: the admin API replaces the whole representation, this keeps the
     * window where another write could be overwritten short.
     */
    private void addDisabledMembers(String realm, String orgName, List<String> userIds) {
        OrganizationRepresentation org = orgs.getByName(realm, orgName);
        if (DisabledMembers.add(org, userIds)) {
            orgs.update(realm, org);
        }
    }

    /**
     * A heavy operation, like setEnabled: refused with a 409 while another change is in progress on the org. Without
     * that, a disable still running would go on disabling members after the deletion, and the list of the members to
     * enable again, kept on the org, would disappear with it.
     */
    @Override
    public void delete(String realm, String orgName) {
        try (HeldLocks ignored = locks.tryAcquire(LockRequest.org(realm, orgName, LockMode.EXCLUSIVE))) {
            OrganizationRepresentation org = orgs.getByName(realm, orgName);

            // first: once the group tree is gone, the service accounts can no longer be found, and their credentials
            // (with their direct reserved roles) would stay valid. A failure half way leaves the org in place: the
            // same call, repeated, finishes the job
            int serviceAccountsDeleted = serviceAccounts.deleteAll(realm, orgName);
            log.info("{} service account(s) of organisation '{}' deleted from realm '{}'",
                    serviceAccountsDeleted, orgName, realm);

            // the account id dies with the org link (#40): cleared on every person member still holding one,
            // while the members can still be found, before the organisation itself goes
            int accountIdsCleared = clearAccountIds(realm, org);
            log.info("{} account id(s) of organisation '{}' cleared from realm '{}'", accountIdsCleared, orgName, realm);

            orgs.delete(realm, org.getId());
            String orgClientId = OrgClients.clientId(orgName);
            clients.findUuid(realm, orgClientId)
                    .ifPresent(clientUuid -> clients.delete(realm, orgClientId, clientUuid));
            String rootPath = OrgGroups.root(orgName);
            groups.findId(realm, rootPath).ifPresentOrElse(
                    groupId -> groups.delete(realm, rootPath, groupId),
                    () -> log.warn("Organisation '{}' had no group {}", orgName, rootPath));

            log.info("Organisation '{}' deleted from realm '{}'", orgName, realm);
        }
    }

    /**
     * Clears account-id on every person member of the organisation that holds one: no write for the others. Service
     * accounts are already gone at this point (deleteAll ran first), so every remaining member is a person.
     *
     * @return the number of account ids cleared
     */
    private int clearAccountIds(String realm, OrganizationRepresentation org) {
        int cleared = 0;
        for (MemberRepresentation member : orgs.members(realm, org.getId())) {
            if (member.firstAttribute(AccountIds.ATTRIBUTE) != null) {
                users.removeAttributes(realm, member.getId(), Set.of(AccountIds.ATTRIBUTE));
                cleared++;
            }
        }
        return cleared;
    }

    /** Creates the org client and its roles, returns the client internal id (not the clientId). */
    private String createOrgClient(String realm, CreateOrgRequest request) {
        String clientUuid = clients.create(realm, orgMapper.toClientRepresentation(request))
                .orElseThrow(() -> new ClientAlreadyExistsException(realm, OrgClients.clientId(request.name())));

        for (OrgRole role : OrgRole.values()) {
            clients.createRole(realm, clientUuid, role.getRoleName(), role.name());
        }
        // org-owner includes org-admin, which includes org-user: Keycloak puts the effective roles in the token,
        // so a security check only ever needs the lowest role it requires
        clients.addComposite(realm, clientUuid, OrgRole.ORG_OWNER.getRoleName(), OrgRole.ORG_ADMIN.getRoleName());
        clients.addComposite(realm, clientUuid, OrgRole.ORG_ADMIN.getRoleName(), OrgRole.ORG_USER.getRoleName());
        // the login client and the client of the API of Orgkeep only put the roles of their scope in their tokens
        // (fullScopeAllowed=false, see RealmProvisioner.ensureDefaults): the core API reads these roles. Deleting the
        // org client removes the mappings
        for (String clientId : List.of(realm, OrgkeepApiClient.CLIENT_ID)) {
            clients.findUuid(realm, clientId)
                    .ifPresent(scopedClientUuid -> clients.addClientRolesToScope(realm, scopedClientUuid, clientUuid));
        }
        return clientUuid;
    }

    /** Creates the group tree of the org, returns the id of the root group /{org}. */
    private String createOrgGroups(String realm, String orgName, String clientUuid) {
        String rootId = groups.createTopLevel(realm, orgName);
        String userGroupsId = groups.createChild(realm, OrgGroups.userGroups(orgName), rootId, OrgGroups.USER_GROUPS);
        groups.createChild(realm, OrgGroups.serviceAccounts(orgName), rootId, OrgGroups.SERVICE_ACCOUNTS);
        groups.createChild(realm, OrgGroups.catalogs(orgName), rootId, OrgGroups.CATALOGS);
        // no role, no attribute: an owner holds org-owner directly and joins no subgroup of /{org}, so it needs
        // this group to get the org's integrator attributes in its token (see OrgGroups.owners)
        groups.createChild(realm, OrgGroups.owners(orgName), rootId, OrgGroups.OWNERS);

        String adminId = groups.createChild(realm, OrgGroups.admin(orgName), userGroupsId, OrgGroups.ADMIN);
        String usersId = groups.createChild(realm, OrgGroups.users(orgName), userGroupsId, OrgGroups.USERS);
        clients.grantToGroup(realm, clientUuid, adminId, OrgRole.ORG_ADMIN.getRoleName());
        clients.grantToGroup(realm, clientUuid, usersId, OrgRole.ORG_USER.getRoleName());
        return rootId;
    }

    private String assignOwner(String realm, String orgId, String clientUuid, CreateOrgRequest request) {
        String ownerId = users.findIdByEmail(realm, request.ownerEmail())
                .orElseGet(() -> createOwner(realm, request));

        // Under the lock of the org, held by create (see ResourceLocks): a disable of the org on this instance runs
        // entirely before (the org is seen disabled, without the owner) or entirely after (the owner is disabled and
        // listed like any member)
        // the org was just created: the owner cannot be a member yet, the result can be ignored
        orgs.addMember(realm, orgId, ownerId);
        // the new org may have been disabled meanwhile (see MemberEligibility.afterJoin): the creation fails and
        // is rolled back, which removes the membership
        MemberEligibility.AfterJoin afterJoin = eligibility.afterJoin(realm, request.name(), ownerId);
        if (afterJoin == MemberEligibility.AfterJoin.DISABLED_WITH_THE_ORG) {
            // only with a disable from another instance of the core, which the lock does not reach. It listed the
            // owner, and disabled it or is about to: the rollback deletes the org and its list, so the owner would
            // stay disabled with no record. Enabled again first, as it was before - unless suspended by the realm
            // owner, which was never enabled
            if (SuspensionAttributes.of(users.get(realm, ownerId)).isEmpty()) {
                users.setEnabled(realm, ownerId, true);
            }
        }
        if (afterJoin != MemberEligibility.AfterJoin.ORG_ENABLED) {
            throw MemberEligibility.disabledOrg(request.name());
        }
        // an existing owner disabled earlier (removed from its org while disabled) is enabled again, like a member
        // added by an org admin (OrgMemberServiceImpl.add); one suspended by the realm owner is not enabled, only
        // the org's choice is recorded (joining, here becoming owner, is the new org's decision)
        UserRepresentation owner = users.get(realm, ownerId);
        if (SuspensionAttributes.of(owner).isPresent()) {
            users.setAttributes(realm, ownerId,
                    Map.of(Suspensions.ORG_CHOICE, SuspensionAttributes.OrgChoice.ENABLED.value()));
        } else if (Boolean.FALSE.equals(owner.isEnabled())) {
            users.setEnabled(realm, ownerId, true);
        }
        clients.grantToUser(realm, clientUuid, ownerId, OrgRole.ORG_OWNER.getRoleName());
        groups.findId(realm, OrgGroups.owners(request.name())).ifPresent(groupId -> groups.join(realm, ownerId, groupId));
        return ownerId;
    }

    /** No session to end: the org is new. Under the ORG X lock of the creation. */
    private void imposeTwoFactorIfOnForAll(String realm, String groupId) {
        if (realms.attribute(realm, TwoFactor.ALL_ORGS_ATTRIBUTE).map(Boolean::parseBoolean).orElse(false)) {
            groups.addRealmRole(realm, groupId, TwoFactor.ENFORCED_ROLE);
        }
    }

    private String createOwner(String realm, CreateOrgRequest request) {
        String ownerId = users.create(realm, orgMapper.toOwnerRepresentation(request));
        // published right away: if the provisioning fails after this, the user is kept and a retry reuses it,
        // without creating it again
        eventBus.publish(UserCreated.ADDRESS,
                new UserCreated(realm, request.name(), ownerId, true, request.ownerPassword() != null));
        return ownerId;
    }

    private void rollback(String realm, String orgName, String orgId, String clientUuid, String groupId, RuntimeException cause) {
        try {
            if (groupId != null) {
                groups.delete(realm, OrgGroups.root(orgName), groupId);
            }
            if (clientUuid != null) {
                clients.delete(realm, OrgClients.clientId(orgName), clientUuid);
            }
            orgs.delete(realm, orgId);
        } catch (RuntimeException rollbackFailure) {
            cause.addSuppressed(rollbackFailure);
        }
    }
}
