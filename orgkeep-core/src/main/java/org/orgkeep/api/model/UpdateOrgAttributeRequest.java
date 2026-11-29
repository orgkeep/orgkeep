package org.orgkeep.api.model;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Sets or replaces the value of one integrator attribute of an organisation. */
public record UpdateOrgAttributeRequest(
        @NotNull
        @Size(min = 1, max = OrgAttributes.MAX_VALUE_LENGTH)
        @Pattern(regexp = OrgAttributes.VALUE_REGEXP)
        String value) { }
