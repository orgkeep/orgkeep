package org.orgkeep.api;

import org.orgkeep.api.model.AccountLookup;
import org.orgkeep.api.model.OrgMember;
import org.orgkeep.api.model.ServiceAccount;

/**
 * Account ids, set by the realm owner only, on members and service accounts: see docs/design/members.md. Unique
 * within the realm, enforced by Orgkeep.
 */
public interface AccountIdService {
    /**
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name
     * @throws org.orgkeep.api.exceptions.MemberNotFoundException if the user is not a person member of this organisation
     * @throws org.orgkeep.api.exceptions.AccountIdTakenException if the value is already held by another user
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress, after a short wait
     */
    OrgMember setMemberAccountId(String realm, String orgName, String userId, String accountId);

    /**
     * Idempotent: a member without an account id is unchanged.
     *
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name
     * @throws org.orgkeep.api.exceptions.MemberNotFoundException if the user is not a person member of this organisation
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress, after a short wait
     */
    OrgMember removeMemberAccountId(String realm, String orgName, String userId);

    /**
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name
     * @throws org.orgkeep.api.exceptions.ServiceAccountNotFoundException if no service account of this organisation has this name
     * @throws org.orgkeep.api.exceptions.AccountIdTakenException if the value is already held by another user
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress, after a short wait
     */
    ServiceAccount setServiceAccountAccountId(String realm, String orgName, String name, String accountId);

    /**
     * Idempotent: a service account without an account id is unchanged.
     *
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name
     * @throws org.orgkeep.api.exceptions.ServiceAccountNotFoundException if no service account of this organisation has this name
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress, after a short wait
     */
    ServiceAccount removeServiceAccountAccountId(String realm, String orgName, String name);

    /**
     * @throws org.orgkeep.api.exceptions.AccountNotFoundException if no account holds this id, or its holder
     *         belongs to no organisation
     */
    AccountLookup lookup(String realm, String accountId);
}
