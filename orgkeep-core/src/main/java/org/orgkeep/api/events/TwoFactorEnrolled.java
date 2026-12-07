package org.orgkeep.api.events;

/**
 * Published on the Vert.x event bus when a member's authenticator app was enrolled through the API (voluntary
 * enrolment, see TotpEnrolmentService). No secret, code or label in it.
 *
 * @param userId the enrolled member
 * @param by     the subject of the caller, null when the token has none
 */
public record TwoFactorEnrolled(String realm, String userId, String by) {
    public static final String ADDRESS = "orgkeep.two-factor-enrolled";
}
