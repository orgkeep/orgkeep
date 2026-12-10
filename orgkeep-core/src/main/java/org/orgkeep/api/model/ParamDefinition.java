package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * A parameter of a product, whose value each org negotiates (e.g. "region"). The rules between the fields
 * (values of an enum, default of the right type) are checked by the service.
 *
 * @param name         lowercase slug, neither "quota" nor "quota-cycle" (standard parameters of every product)
 * @param required     an org must have a value: given at assignment, or the default
 * @param defaultValue optional, applied when an org gives no value
 * @param values       the allowed values of an enum, empty for the other types
 */
public record ParamDefinition(
    @NotBlank
    @Size(max = 50)
    @Slug
    String name,
    @NotNull
    ParamType type,
    // required and values: always written in a response, so required in the contract (a request without them reads
    // false and empty)
    @Schema(required = true) boolean required,
    @Size(max = 100)
    @Schema(nullable = true) String defaultValue,
    @Schema(required = true) List<@NotBlank @Size(max = 100) String> values){

    public ParamDefinition {
        values = values == null ? List.of() : List.copyOf(values);
    }
}
