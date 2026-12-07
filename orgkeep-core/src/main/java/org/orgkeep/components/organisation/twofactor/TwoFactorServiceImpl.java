package org.orgkeep.components.organisation.twofactor;

import io.vertx.core.eventbus.EventBus;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.OrganizationRepresentation;
import org.orgkeep.api.TwoFactorService;
import org.orgkeep.api.events.TwoFactorAllOrganisationsChanged;
import org.orgkeep.api.events.TwoFactorPolicyChanged;
import org.orgkeep.api.events.TwoFactorReset;
import org.orgkeep.api.exceptions.MemberNotFoundException;
import org.orgkeep.api.exceptions.OperationNotAllowedException;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.exceptions.ResourceBusyException;
import org.orgkeep.api.model.OrgClients;
import org.orgkeep.api.model.OrgGroups;
import org.orgkeep.api.model.OrgRole;
import org.orgkeep.api.model.TwoFactor;
import org.orgkeep.api.model.TwoFactorPolicy;
import org.orgkeep.api.model.TwoFactorRealmPolicy;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockMode;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.ResourceLocks;
import org.orgkeep.components.organisation.member.Members;
import org.orgkeep.components.organisation.serviceaccount.ServiceAccounts;
import org.orgkeep.components.realm.twofactor.TwoFactorRealmSetup;
import org.orgkeep.repository.keycloak.KeycloakClients;
import org.orgkeep.repository.keycloak.KeycloakGroups;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import org.orgkeep.repository.keycloak.KeycloakRealms;
import org.orgkeep.repository.keycloak.KeycloakUsers;

import org.keycloak.representations.idm.CredentialRepresentation;

import java.util.Optional;
import java.util.Set;

/**
 * The policy is a role mapping on the root group /{org} (see TwoFactor): a member joins a group under it and
 * inherits the role, so a member added later needs nothing. Every write is idempotent and ends with the same steps,
 * so that a call that failed half way finishes when repeated.
 */
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class TwoFactorServiceImpl implements TwoFactorService {
    private final KeycloakOrgs orgs;
    private final KeycloakGroups groups;
    private final KeycloakUsers users;
    private final KeycloakRealms realms;
    private final ResourceLocks locks;
    private final TwoFactorRealmSetup setup;
    private final EventBus eventBus;
    private final KeycloakClients clients;
    private final ServiceAccounts serviceAccounts;

    @Override
    public TwoFactorPolicy policy(String realm, String org) {
        orgs.getByName(realm, org);
        return policyOf(realm, org, rootGroupId(realm, org));
    }

    @Override
    public TwoFactorPolicy setRequired(String realm, String org, boolean required, String callerId, boolean byRealmOwner) {
        OrganizationRepresentation organisation = orgs.getByName(realm, org);
        String groupId = rootGroupId(realm, org);
        // a heavy operation like OrgServiceImpl.setEnabled (sessions are ended in a loop): one try, no wait
        try (HeldLocks ignored = locks.tryAcquire(LockRequest.org(realm, org, LockMode.EXCLUSIVE))) {
            if (required) {
                setup.check(realm);
            } else if (groups.realmRoles(realm, groupId).contains(TwoFactor.ENFORCED_ROLE)) {
                throw new OperationNotAllowedException("Two-factor authentication is imposed by your provider");
            }
            applyRole(realm, groupId, TwoFactor.REQUIRED_ROLE, required);
            if (required) {
                endSessions(realm, organisation.getId());
            }
            TwoFactorPolicy policy = policyOf(realm, org, groupId);
            publish(realm, org, policy,
                    byRealmOwner ? TwoFactor.SOURCE_REALM_OWNER : TwoFactor.SOURCE_ORG_ADMIN, callerId);
            return policy;
        }
    }

    @Override
    public TwoFactorPolicy setEnforced(String realm, String org, boolean enforced, String callerId) {
        OrganizationRepresentation organisation = orgs.getByName(realm, org);
        String groupId = rootGroupId(realm, org);
        try (HeldLocks ignored = locks.tryAcquire(LockRequest.org(realm, org, LockMode.EXCLUSIVE))) {
            if (enforced) {
                setup.check(realm);
            } else if (allOrganisationsOn(realm)) {
                throw new OperationNotAllowedException("Two-factor authentication is imposed on all organisations");
            }
            applyRole(realm, groupId, TwoFactor.ENFORCED_ROLE, enforced);
            if (enforced) {
                endSessions(realm, organisation.getId());
            }
            TwoFactorPolicy policy = policyOf(realm, org, groupId);
            publish(realm, org, policy, TwoFactor.SOURCE_REALM_OWNER, callerId);
            return policy;
        }
    }

    @Override
    public TwoFactorRealmPolicy allOrganisations(String realm) {
        return new TwoFactorRealmPolicy(allOrganisationsOn(realm));
    }

    /**
     * The attribute is written <b>before</b> the organisations are listed, and OrgServiceImpl.create reads it only
     * once its org exists: an org is either listed here or reads "true" itself, none escapes (the same reasoning as
     * OrgServiceImpl.disable marking the org before reading its members). Each organisation is taken in turn under
     * its own lock; one that is busy stops the call, which the same call repeated finishes.
     */
    @Override
    public TwoFactorRealmPolicy setAllOrganisations(String realm, boolean allOrganisations, String callerId) {
        try (HeldLocks ignored = locks.tryAcquire(LockRequest.twoFactorRealm(realm))) {
            if (allOrganisations) {
                setup.check(realm);
                realms.setAttribute(realm, TwoFactor.ALL_ORGS_ATTRIBUTE, "true");
            } else {
                realms.removeAttribute(realm, TwoFactor.ALL_ORGS_ATTRIBUTE);
            }
            int done = 0;
            for (String org : orgs.names(realm)) {
                if (applyToOrganisation(realm, org, allOrganisations, callerId)) {
                    done++;
                }
            }
            log.info("Two-factor authentication {} on {} organisation(s) of realm '{}'",
                    allOrganisations ? "imposed" : "no longer imposed", done, realm);
            eventBus.publish(TwoFactorAllOrganisationsChanged.ADDRESS,
                    new TwoFactorAllOrganisationsChanged(realm, allOrganisations, callerId));
            return new TwoFactorRealmPolicy(allOrganisations);
        }
    }

    /**
     * The cheap refusals come first, without a lock, in the decided order: not a person member (404), the caller
     * themselves, an owner (unless the caller is the realm owner). Then ORG is locked shared and the user
     * exclusively (a short write), the membership is read again, the credentials removed and the sessions ended.
     * Nothing about {@code enabled} or the suspension: a disabled or suspended member can be reset, and the call
     * never writes the user. Repeating it finishes a call that failed half way.
     */
    @Override
    public void reset(String realm, String org, String userId, String callerId, boolean callerIsRealmOwner) {
        if (callerId == null || callerId.isBlank()) {
            // a caller without id cannot be told from the member: the resource refuses it before (401)
            throw new IllegalArgumentException("callerId is required");
        }
        OrganizationRepresentation organisation = orgs.getByName(realm, org);
        if (!Members.isPerson(orgs, serviceAccounts, realm, organisation, userId)) {
            throw new MemberNotFoundException(org, userId);
        }
        if (userId.equals(callerId)) {
            throw new OperationNotAllowedException("You cannot reset your own second factor");
        }
        if (!callerIsRealmOwner && isOwner(realm, org, userId)) {
            // neutral: says no more than the refusal itself
            throw new OperationNotAllowedException("The second factor of this member cannot be reset");
        }
        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, org, LockMode.SHARED),
                LockRequest.userById(realm, userId, LockMode.EXCLUSIVE))) {
            // a remove may have passed between the first check and the locks
            if (!Members.isPerson(orgs, serviceAccounts, realm, orgs.getByName(realm, org), userId)) {
                throw new MemberNotFoundException(org, userId);
            }
            for (CredentialRepresentation credential : users.credentials(realm, userId)) {
                if (TwoFactor.OTP_CREDENTIAL.equals(credential.getType())) {
                    users.deleteCredential(realm, userId, credential.getId());
                }
            }
            users.logout(realm, userId);
            eventBus.publish(TwoFactorReset.ADDRESS, new TwoFactorReset(realm, org, userId, callerId));
        }
    }

    private boolean isOwner(String realm, String org, String userId) {
        return clients.findUuid(realm, OrgClients.clientId(org))
                .map(clientUuid -> clients.directRolesOf(realm, clientUuid, userId).contains(OrgRole.ORG_OWNER.getRoleName()))
                .orElse(false);
    }

    /** @return false when the organisation was skipped (no root group, or deleted since it was listed) */
    private boolean applyToOrganisation(String realm, String org, boolean enforce, String callerId) {
        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, org, LockMode.EXCLUSIVE))) {
            Optional<OrganizationRepresentation> organisation = orgs.findByName(realm, org);
            Optional<String> groupId = groups.findId(realm, OrgGroups.root(org));
            if (organisation.isEmpty() || groupId.isEmpty()) {
                log.warn("Organisation '{}' of realm '{}' has no root group or was deleted: skipped by the "
                        + "two-factor setting for all organisations", org, realm);
                return false;
            }
            applyRole(realm, groupId.get(), TwoFactor.ENFORCED_ROLE, enforce);
            if (enforce) {
                endSessions(realm, organisation.get().getId());
            }
            publish(realm, org, policyOf(realm, org, groupId.get()), TwoFactor.SOURCE_REALM_OWNER, callerId);
            return true;
        } catch (ResourceBusyException e) {
            throw ResourceBusyException.inOrganisation(org);
        }
    }

    private TwoFactorPolicy policyOf(String realm, String org, String groupId) {
        Set<String> roles = groups.realmRoles(realm, groupId);
        boolean enforced = roles.contains(TwoFactor.ENFORCED_ROLE);
        boolean required = enforced || roles.contains(TwoFactor.REQUIRED_ROLE);
        return new TwoFactorPolicy(required, enforced, allOrganisationsOn(realm));
    }

    private boolean allOrganisationsOn(String realm) {
        return realms.attribute(realm, TwoFactor.ALL_ORGS_ATTRIBUTE).map(Boolean::parseBoolean).orElse(false);
    }

    private String rootGroupId(String realm, String org) {
        return groups.findId(realm, OrgGroups.root(org)).orElseThrow(() -> new OrgNotFoundException(realm, org));
    }

    private void applyRole(String realm, String groupId, String role, boolean mapped) {
        if (mapped) {
            groups.addRealmRole(realm, groupId, role);
        } else {
            groups.removeRealmRole(realm, groupId, role);
        }
    }

    /**
     * Ends the sessions of every member of the organisation (service accounts included, their logout is harmless):
     * their refresh tokens stop working and the next login goes through the new policy. Done on every request that
     * turns the policy on, even one already on, so that a call that failed half way finishes when repeated.
     */
    private void endSessions(String realm, String orgId) {
        orgs.members(realm, orgId).forEach(member -> users.logout(realm, member.getId()));
    }

    private void publish(String realm, String org, TwoFactorPolicy policy, String source, String callerId) {
        eventBus.publish(TwoFactorPolicyChanged.ADDRESS,
                new TwoFactorPolicyChanged(realm, org, policy.required(), policy.enforced(), source, callerId));
    }
}
