package org.orgkeep.api.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

import java.util.List;

/**
 * @param name        role name in the catalog, group name under /{org}/catalogs/{catalog} and prefix of the product
 *                    features, hence restricted to a lowercase slug
 * @param displayName name shown to the realm owner and the org admins
 * @param description optional
 * @param features    optional, the features of the product
 * @param params      optional, the parameter schema besides the standard quota and cycle
 * @param replaces    optional, the product of the same catalog this one replaces (a new version of it): when this
 *                    product is first assigned to an org that has the replaced one, the choices of the teams giving the
 *                    replaced product are carried over. Set at creation only
 */
public record CreateProductRequest(
    @NotBlank
    @Size(max = 50)
    @Slug
    String name,
    @NotBlank
    @Size(max = 255)
    String displayName,
    @Size(max = 255)
    @Schema(nullable = true) String description,
    List<@Valid Feature> features,
    List<@Valid ParamDefinition> params,
    @Size(max = 50)
    @Slug
    String replaces){

    public CreateProductRequest {
        features = features == null ? List.of() : List.copyOf(features);
        params = params == null ? List.of() : List.copyOf(params);
    }

    /** A product without features nor parameters: the simplest case. */
    public CreateProductRequest(String name, String displayName, String description) {
        this(name, displayName, description, List.of(), List.of(), null);
    }

    /** A product with features and parameters that replaces no other. */
    public CreateProductRequest(String name, String displayName, String description, List<Feature> features,
                                List<ParamDefinition> params) {
        this(name, displayName, description, features, params, null);
    }
}
