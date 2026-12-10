package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * A catalog of products.
 *
 * @param name         clientId of the catalog client, also the name of its claim in the access tokens
 * @param productCount number of products of the catalog
 */
public record Catalog(
    String name,
    @Schema(nullable = true) String displayName,
    @Schema(nullable = true) String description,
    int productCount){ }
