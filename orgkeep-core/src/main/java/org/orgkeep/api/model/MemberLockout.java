package org.orgkeep.api.model;

import java.time.Instant;

/**
 * Whether Keycloak currently refuses a member's logins after repeated failed attempts (temporary or permanent
 * lockout, see KeycloakUsers.lockout). The account itself (enabled) is not changed by a lock. No failure count
 * (Keycloak's own count can undercount, measured against Keycloak's quick-login check) and no IP address are
 * exposed.
 *
 * @param locked      Keycloak currently refuses this member's logins, whatever the password given
 * @param lastFailure time of the last failed login, null when there was none
 */
public record MemberLockout(boolean locked, Instant lastFailure) {
}
