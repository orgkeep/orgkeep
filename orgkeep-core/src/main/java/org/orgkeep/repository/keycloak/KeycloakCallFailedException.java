package org.orgkeep.repository.keycloak;

/**
 * A write to Keycloak was refused (a status other than 2xx). Still an IllegalStateException, as it was before this
 * class existed: it only lets a caller that runs in the background tell a Keycloak failure from a programming error.
 */
public class KeycloakCallFailedException extends IllegalStateException {
    public KeycloakCallFailedException(String message) {
        super(message);
    }
}
