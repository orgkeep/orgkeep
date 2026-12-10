package org.orgkeep.api.model;

import jakarta.validation.constraints.NotBlank;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * Replaces what the realm owner may change of a catalog. Its name cannot change: it is the clientId, the client scope
 * and the claim name the applications read.
 *
 * @param displayName name shown to the realm owner and the org admins
 * @param description optional, absent = no description
 */
public record UpdateCatalogRequest(
    @NotBlank
    String displayName,
    @Schema(nullable = true) String description){ }
