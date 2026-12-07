package org.orgkeep.api.model;

import jakarta.validation.constraints.NotNull;

public record TwoFactorAllOrganisationsRequest(@NotNull Boolean allOrganisations) { }
