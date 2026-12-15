package org.orgkeep.components.organisation.account;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.OrganizationRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.orgkeep.api.AccountIdService;
import org.orgkeep.api.exceptions.AccountIdTakenException;
import org.orgkeep.api.exceptions.AccountNotFoundException;
import org.orgkeep.api.exceptions.MemberNotFoundException;
import org.orgkeep.api.exceptions.OperationNotAllowedException;
import org.orgkeep.api.exceptions.ResourceBusyException;
import org.orgkeep.api.model.AccountIds;
import org.orgkeep.api.model.AccountLookup;
import org.orgkeep.api.model.OrgMember;
import org.orgkeep.api.model.OrgRole;
import org.orgkeep.api.model.ServiceAccount;
import org.orgkeep.components.catalog.CatalogSetup;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockMode;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.ResourceLocks;
import org.orgkeep.components.organisation.member.MemberMapper;
import org.orgkeep.components.organisation.member.Members;
import org.orgkeep.components.organisation.member.invitation.InvitationMailer;
import org.orgkeep.components.organisation.serviceaccount.ServiceAccountMapper;
import org.orgkeep.components.organisation.serviceaccount.ServiceAccounts;
import org.orgkeep.repository.keycloak.KeycloakClients;
import org.orgkeep.repository.keycloak.KeycloakGroups;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import org.orgkeep.repository.keycloak.KeycloakUsers;
import org.orgkeep.util.LogSafe;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Account ids, set by the realm owner only (see docs/design/members.md). Unique in the realm, enforced here: a
 * value taken is 409, under a lock on the value (ACCOUNT_ID) so two writes of the same value on two users never
 * both pass the uniqueness check.
 */
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class AccountIdServiceImpl implements AccountIdService {
    private final KeycloakOrgs orgs;
    private final KeycloakClients clients;
    private final KeycloakGroups groups;
    private final KeycloakUsers users;
    private final ServiceAccounts serviceAccounts;
    private final MemberMapper memberMapper;
    private final ServiceAccountMapper serviceAccountMapper;
    private final InvitationMailer invitations;
    private final CatalogSetup catalogSetup;
    private final ResourceLocks locks;

    @Override
    public OrgMember setMemberAccountId(String realm, String orgName, String userId, String accountId) {
        OrganizationRepresentation org = orgs.getByName(realm, orgName);
        if (!Members.isPerson(orgs, serviceAccounts, realm, org, userId)) {
            throw new MemberNotFoundException(orgName, userId);
        }

        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, orgName, LockMode.SHARED),
                LockRequest.userById(realm, userId, LockMode.EXCLUSIVE),
                LockRequest.accountId(realm, accountId))) {
            OrganizationRepresentation current = orgs.getByName(realm, orgName);
            if (!Members.isPerson(orgs, serviceAccounts, realm, current, userId)) {
                throw new MemberNotFoundException(orgName, userId);
            }
            setAccountId(realm, userId, accountId);
            log.info("Account id of member {} of organisation '{}' in realm '{}' set", LogSafe.of(userId),
                    LogSafe.of(orgName), LogSafe.of(realm));
        }
        return memberOf(realm, orgName, userId);
    }

    @Override
    public OrgMember removeMemberAccountId(String realm, String orgName, String userId) {
        OrganizationRepresentation org = orgs.getByName(realm, orgName);
        if (!Members.isPerson(orgs, serviceAccounts, realm, org, userId)) {
            throw new MemberNotFoundException(orgName, userId);
        }

        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, orgName, LockMode.SHARED),
                LockRequest.userById(realm, userId, LockMode.EXCLUSIVE))) {
            OrganizationRepresentation current = orgs.getByName(realm, orgName);
            if (!Members.isPerson(orgs, serviceAccounts, realm, current, userId)) {
                throw new MemberNotFoundException(orgName, userId);
            }
            users.removeAttributes(realm, userId, List.of(AccountIds.ATTRIBUTE));
            log.info("Account id of member {} of organisation '{}' in realm '{}' removed", LogSafe.of(userId),
                    LogSafe.of(orgName), LogSafe.of(realm));
        }
        return memberOf(realm, orgName, userId);
    }

    @Override
    public ServiceAccount setServiceAccountAccountId(String realm, String orgName, String name, String accountId) {
        orgs.getByName(realm, orgName);
        ServiceAccounts.Resolved first = serviceAccounts.resolve(realm, orgName, name);

        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, orgName, LockMode.SHARED),
                LockRequest.userById(realm, first.user().getId(), LockMode.EXCLUSIVE),
                LockRequest.accountId(realm, accountId))) {
            orgs.getByName(realm, orgName);
            ServiceAccounts.Resolved resolved = serviceAccounts.resolve(realm, orgName, name);
            requireSameUser(first, resolved);
            setAccountId(realm, resolved.user().getId(), accountId);
            log.info("Account id of service account '{}' of organisation '{}' in realm '{}' set", LogSafe.of(name),
                    LogSafe.of(orgName), LogSafe.of(realm));
            return serviceAccountOf(realm, orgName, resolved);
        }
    }

    @Override
    public ServiceAccount removeServiceAccountAccountId(String realm, String orgName, String name) {
        orgs.getByName(realm, orgName);
        ServiceAccounts.Resolved first = serviceAccounts.resolve(realm, orgName, name);

        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, orgName, LockMode.SHARED),
                LockRequest.userById(realm, first.user().getId(), LockMode.EXCLUSIVE))) {
            orgs.getByName(realm, orgName);
            ServiceAccounts.Resolved resolved = serviceAccounts.resolve(realm, orgName, name);
            requireSameUser(first, resolved);
            users.removeAttributes(realm, resolved.user().getId(), List.of(AccountIds.ATTRIBUTE));
            log.info("Account id of service account '{}' of organisation '{}' in realm '{}' removed", LogSafe.of(name),
                    LogSafe.of(orgName), LogSafe.of(realm));
            return serviceAccountOf(realm, orgName, resolved);
        }
    }

    /**
     * Guards against the service account being deleted and recreated under the same name between the first
     * resolve (which picks the USER lock) and this one, taken under that lock: it would then cover the stale,
     * already-deleted user id, not the new one. Refused as a change in progress: the same call again resolves
     * and locks the user that actually exists now.
     */
    private static void requireSameUser(ServiceAccounts.Resolved first, ServiceAccounts.Resolved resolved) {
        if (!first.user().getId().equals(resolved.user().getId())) {
            throw new ResourceBusyException();
        }
    }

    /**
     * Exact match only (findByAttribute). None: 404. More than one: 409 (only possible through the console). One:
     * its organisation (never null, Orgkeep clears the value when a holder leaves its org); in no organisation: 404,
     * the same neutral message as an unknown value. Whether it is a service account of that org fills
     * serviceAccount.
     */
    @Override
    public AccountLookup lookup(String realm, String accountId) {
        List<UserRepresentation> holders = users.findByAttribute(realm, AccountIds.ATTRIBUTE, accountId);
        if (holders.isEmpty()) {
            throw new AccountNotFoundException();
        }
        if (holders.size() > 1) {
            throw new OperationNotAllowedException("Account id '%s' is held by more than one user".formatted(accountId));
        }
        UserRepresentation holder = holders.getFirst();
        List<String> orgNames = orgs.organisationsOf(realm, holder.getId());
        if (orgNames.isEmpty()) {
            throw new AccountNotFoundException();
        }
        String orgName = orgNames.getFirst();
        boolean serviceAccount = serviceAccounts.isServiceAccountUser(realm, orgName, holder.getId());
        String serviceAccountName = serviceAccount ? ServiceAccounts.nameOfUser(orgName, holder) : null;
        // the stored value, not the input: Keycloak matches account ids case-insensitively, so a search for
        // "c-42" must still answer "C-42" if that is how it was set
        return new AccountLookup(holder.firstAttribute(AccountIds.ATTRIBUTE), orgName, holder.getId(), serviceAccountName);
    }

    /**
     * Idempotent (a user already holding this value is left unchanged), then the uniqueness check (any other
     * holder, 409), then the write, then the guard: a realm created before this feature has no declaration and the
     * attribute would silently not be written.
     */
    private void setAccountId(String realm, String userId, String accountId) {
        UserRepresentation user = users.get(realm, userId);
        if (accountId.equals(user.firstAttribute(AccountIds.ATTRIBUTE))) {
            return;
        }
        boolean takenByAnother = users.findByAttribute(realm, AccountIds.ATTRIBUTE, accountId).stream()
                .anyMatch(holder -> !holder.getId().equals(userId));
        if (takenByAnother) {
            throw new AccountIdTakenException();
        }
        users.setAttributes(realm, userId, Map.of(AccountIds.ATTRIBUTE, accountId));

        UserRepresentation written = users.get(realm, userId);
        if (written.firstAttribute(AccountIds.ATTRIBUTE) == null) {
            throw new IllegalStateException(("Realm '%s' does not declare the account id attribute in its user "
                    + "profile: it was created before this feature and must be recreated (no migration in 0.x)")
                    .formatted(realm));
        }
    }

    /** One member, built like OrgMemberServiceImpl.setEnabled and AccountSuspensionServiceImpl build it. */
    private OrgMember memberOf(String realm, String orgName, String userId) {
        UserRepresentation user = users.get(realm, userId);
        OrgRole role = Members.roleOf(clients, groups, realm, orgName, userId);
        return memberMapper.toOrgMember(user, role, invitations.isPending(user, role));
    }

    /** One service account, built like ServiceAccountServiceImpl builds it. */
    private ServiceAccount serviceAccountOf(String realm, String orgName, ServiceAccounts.Resolved resolved) {
        ClientRepresentation client = resolved.client();
        Map<String, String> catalogScopeIds = catalogSetup.catalogScopeIds(realm);
        Set<String> defaultScopeIds = clients.defaultScopeIds(realm, client.getId());
        List<String> defaultCatalogs = catalogScopeIds.entrySet().stream()
                .filter(catalog -> defaultScopeIds.contains(catalog.getValue()))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
        UserRepresentation user = users.get(realm, resolved.user().getId());
        return serviceAccountMapper.toServiceAccount(ServiceAccounts.nameOf(orgName, client.getClientId()), client,
                user, defaultCatalogs, serviceAccounts.teamsOf(realm, orgName, user.getId()));
    }
}
