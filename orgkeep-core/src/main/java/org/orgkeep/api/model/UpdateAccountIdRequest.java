package org.orgkeep.api.model;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Sets the account id of a member or a service account. */
public record UpdateAccountIdRequest(
        @NotNull
        @Size(min = 1, max = AccountIds.MAX_LENGTH)
        @Pattern(regexp = AccountIds.VALUE_REGEXP)
        String accountId) { }
