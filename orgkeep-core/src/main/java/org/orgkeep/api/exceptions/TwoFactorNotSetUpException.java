package org.orgkeep.api.exceptions;

/**
 * The realm has no two-factor setup (roles, browser flow): it was created before two-factor support, or the realm
 * owner rebound another browser flow. A server-side problem (500), not a refusal of the request.
 */
public class TwoFactorNotSetUpException extends RuntimeException {
    public TwoFactorNotSetUpException(String cause) {
        super("This realm has no two-factor setup (%s); it was created before two-factor support".formatted(cause));
    }
}
