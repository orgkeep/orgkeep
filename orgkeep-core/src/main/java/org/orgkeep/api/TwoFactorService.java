package org.orgkeep.api;

import org.orgkeep.api.model.TwoFactorPolicy;
import org.orgkeep.api.model.TwoFactorRealmPolicy;

/**
 * The second factor required by an organisation for all its members, and the realm owner's "all organisations"
 * setting. The policy is two realm roles mapped on the root group /{org}: otp-required (org admin) and
 * otp-enforced (realm owner, composite of the first); the realm's browser flow reads them.
 */
public interface TwoFactorService {
    /**
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name, or it has no root group
     */
    TwoFactorPolicy policy(String realm, String org);

    /**
     * Maps or unmaps otp-required. Turning it on ends the sessions of every member.
     *
     * @param callerId the subject of the caller, for the event; may be null
     * @param byRealmOwner whether the caller is the realm owner (acting as an org admin), for the event source
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name, or it has no root group
     * @throws org.orgkeep.api.exceptions.OperationNotAllowedException turning off while otp-enforced is mapped
     * @throws org.orgkeep.api.exceptions.ResourceBusyException a change is in progress on the organisation
     * @throws org.orgkeep.api.exceptions.TwoFactorNotSetUpException turning on in a realm without setup
     */
    TwoFactorPolicy setRequired(String realm, String org, boolean required, String callerId, boolean byRealmOwner);

    /**
     * Maps or unmaps otp-enforced (realm owner). Turning it on ends the sessions of every member.
     *
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name, or it has no root group
     * @throws org.orgkeep.api.exceptions.OperationNotAllowedException turning off while "all organisations" is on
     * @throws org.orgkeep.api.exceptions.ResourceBusyException a change is in progress on the organisation
     * @throws org.orgkeep.api.exceptions.TwoFactorNotSetUpException turning on in a realm without setup
     */
    TwoFactorPolicy setEnforced(String realm, String org, boolean enforced, String callerId);

    TwoFactorRealmPolicy allOrganisations(String realm);

    /**
     * Imposes (or lifts) otp-enforced on every organisation of the realm, present and future. Every step is
     * idempotent: after a failure, the same call finishes the job.
     *
     * @throws org.orgkeep.api.exceptions.ResourceBusyException another toggle is running, or an organisation is busy
     *         (the call stopped there: repeat it)
     * @throws org.orgkeep.api.exceptions.TwoFactorNotSetUpException turning on in a realm without setup
     */
    TwoFactorRealmPolicy setAllOrganisations(String realm, boolean allOrganisations, String callerId);

    /**
     * Removes every TOTP credential of a member (lost phone), then ends their sessions. Idempotent. A disabled or
     * suspended member can be reset. If the organisation requires a second factor, the member enrols again at their
     * next login.
     *
     * @param callerId the subject of the caller, required
     * @param callerIsRealmOwner the realm owner may reset an owner of the organisation, an org admin may not
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException unknown organisation
     * @throws org.orgkeep.api.exceptions.MemberNotFoundException the user is not a person member of the organisation
     * @throws org.orgkeep.api.exceptions.OperationNotAllowedException the caller themselves, or an owner when the
     *         caller is not the realm owner
     * @throws org.orgkeep.api.exceptions.ResourceBusyException a change is in progress
     */
    void reset(String realm, String org, String userId, String callerId, boolean callerIsRealmOwner);
}
