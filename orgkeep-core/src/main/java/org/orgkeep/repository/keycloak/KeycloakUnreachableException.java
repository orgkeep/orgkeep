package org.orgkeep.repository.keycloak;

/**
 * Keycloak did not answer at all (connection failure) or answered with a server error (5xx): the caller can tell
 * this apart from a configuration error (wrong secret, missing realm) and retry it at startup.
 */
public class KeycloakUnreachableException extends IllegalStateException {
    public KeycloakUnreachableException(String message, Throwable cause) {
        super(message, cause);
    }
}
