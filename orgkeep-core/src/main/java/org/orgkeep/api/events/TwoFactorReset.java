package org.orgkeep.api.events;

/**
 * Published on the Vert.x event bus when the second factor of a member is reset (their TOTP credentials removed and
 * their sessions ended). Even a repeated call publishes it. No credential, secret or label in it.
 *
 * @param userId the member whose second factor was reset
 * @param by     the subject of the caller
 */
public record TwoFactorReset(String realm, String org, String userId, String by) {
    public static final String ADDRESS = "orgkeep.two-factor-reset";
}
