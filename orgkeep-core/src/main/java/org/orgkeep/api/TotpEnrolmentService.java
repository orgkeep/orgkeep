package org.orgkeep.api;

import org.orgkeep.api.model.ConfirmTotpRequest;
import org.orgkeep.api.model.TotpEnrolment;

/**
 * Voluntary enrolment of a member's authenticator app (TOTP) by the realm owner's backend, without a Keycloak page.
 * Refused for a member whose organisation requires a second factor: Keycloak's own enrolment page handles that
 * case. Refused when the member already has an authenticator: a reset comes first.
 */
public interface TotpEnrolmentService {
    /**
     * Generates a secret and the otpauth URI. Nothing is written.
     *
     * @throws org.orgkeep.api.exceptions.UserNotFoundException the user is unknown, not a person, or in no organisation
     * @throws org.orgkeep.api.exceptions.OperationNotAllowedException the organisation requires a second factor, the
     *         user already has an authenticator, or the realm's OTP policy is not TOTP
     */
    TotpEnrolment start(String realm, String userId);

    /**
     * Checks the code against the secret, then stores the credential.
     *
     * @param callerId the subject of the caller, for the event; may be null
     * @throws org.orgkeep.api.exceptions.InvalidRequestException wrong code
     * @throws org.orgkeep.api.exceptions.UserNotFoundException as for {@link #start}
     * @throws org.orgkeep.api.exceptions.OperationNotAllowedException as for {@link #start}, or the user got another
     *         authenticator meanwhile (the one just stored is removed)
     * @throws org.orgkeep.api.exceptions.ResourceBusyException a change is in progress on the user
     */
    void confirm(String realm, String userId, ConfirmTotpRequest request, String callerId);
}
