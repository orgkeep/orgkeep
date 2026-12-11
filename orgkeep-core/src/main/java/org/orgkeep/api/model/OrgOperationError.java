package org.orgkeep.api.model;

/**
 * Why a background operation on an organisation stopped. A code, never an exception message: the details are in the
 * logs of the core only.
 */
public enum OrgOperationError {
    /** A call to Keycloak failed: connection error, 5xx, or an unexpected 4xx. */
    KEYCLOAK_ERROR,
    /** Any other exception. */
    UNEXPECTED
}
