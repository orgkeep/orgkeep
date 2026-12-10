package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import java.util.List;

/**
 * A product of a catalog.
 *
 * @param catalog  the catalog of the product: a product only exists in its catalog
 * @param name     name of the product role in the catalog client, hence in resource_access.&lt;catalog&gt;.roles
 * @param features features of the product, sorted by name. May be empty
 * @param metered  true if at least one of its features is metered: no access role nor quota of product in the tokens,
 *                 a quota per metered feature bought. Derived from the features, never stored
 * @param params   parameter schema, sorted by name, besides the standard quota and cycle
 * @param replaces the product of the same catalog this one replaces, set at creation, null if none; its team grants are
 *                 carried over when this product is first assigned to an org. Returned as stored, even if that product
 *                 was deleted since
 * @param orgCount number of organisations the product is assigned to
 */
public record Product(
    String catalog,
    String name,
    @Schema(nullable = true) String displayName,
    @Schema(nullable = true) String description,
    List<Feature> features,
    boolean metered,
    List<ParamDefinition> params,
    @Schema(nullable = true) String replaces,
    int orgCount){ }
