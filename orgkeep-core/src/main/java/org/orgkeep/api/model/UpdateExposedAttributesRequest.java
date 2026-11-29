package org.orgkeep.api.model;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Replaces the whole set of exposed keys. Duplicates in the list collapse into one. */
public record UpdateExposedAttributesRequest(
        @NotNull
        List<@NotNull @Size(min = 1, max = OrgAttributes.MAX_KEY_LENGTH) @Pattern(regexp = OrgAttributes.KEY_REGEXP) String> keys) { }
