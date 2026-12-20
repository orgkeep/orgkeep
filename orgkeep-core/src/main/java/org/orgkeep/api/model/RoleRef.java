package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * A role mapping on a group.
 *
 * @param client the clientId of the client holding the role, null for a realm role
 */
public record RoleRef(@Schema(nullable = true) String client, String role) { }
