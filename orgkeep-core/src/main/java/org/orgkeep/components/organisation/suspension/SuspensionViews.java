package org.orgkeep.components.organisation.suspension;

import org.orgkeep.api.model.OrgMember;
import org.orgkeep.api.model.ServiceAccount;
import org.orgkeep.api.model.Suspension;

/**
 * Hides {@code suspendedBy} and {@code accountId} from an org admin: the suspension's reason and date are shown to
 * org admins too, but who suspended an account and its account id (the realm owner's reference for its customer's
 * account) are for the realm owner only. Used by {@code OrgAdminResource} and {@code ServiceAccountsResource}; the
 * realm owner's own endpoints ({@code SuspensionsResource}, {@code AccountIdsResource}) always see both.
 */
public final class SuspensionViews {
    private SuspensionViews() {
    }

    public static OrgMember forCaller(OrgMember member, boolean realmOwner) {
        if (realmOwner) {
            return member;
        }
        return new OrgMember(member.id(), member.username(), member.email(), member.firstName(), member.lastName(),
                member.enabled(), member.role(), member.invitationPending(), hide(member.suspension()), null, member.twoFactor());
    }

    public static ServiceAccount forCaller(ServiceAccount serviceAccount, boolean realmOwner) {
        if (realmOwner) {
            return serviceAccount;
        }
        return new ServiceAccount(serviceAccount.name(), serviceAccount.clientId(), serviceAccount.userId(),
                serviceAccount.description(), serviceAccount.enabled(), serviceAccount.defaultCatalogs(),
                serviceAccount.teams(), hide(serviceAccount.suspension()), null);
    }

    /** Null when the account is not suspended: kept with the suspension and the account id both cleared. */
    private static Suspension hide(Suspension suspension) {
        return suspension == null ? null : new Suspension(suspension.reason(), suspension.suspendedAt(), null);
    }
}
