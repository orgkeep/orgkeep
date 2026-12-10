package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * A user or a service account holding a role directly (not through a group).
 *
 * @param email          null for a service account
 * @param serviceAccount the clientId of the service account, null for a user
 * @param org            the org of the service account (the attribute of its client), null for a user
 */
public record RoleHolder(
    String userId,
    String username,
    @Schema(nullable = true) String email,
    @Schema(nullable = true) String serviceAccount,
    @Schema(nullable = true) String org){ }
