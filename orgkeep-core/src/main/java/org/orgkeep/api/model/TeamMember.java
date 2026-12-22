package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * A person of a team, as a team manager sees them: what is needed to recognise the person, nothing else (no role, no
 * suspension, no lockout, no account id).
 *
 * @param id Keycloak user id
 */
public record TeamMember(
    String id,
    String username,
    @Schema(nullable = true) String email,
    @Schema(nullable = true) String firstName,
    @Schema(nullable = true) String lastName,
    boolean enabled){ }
