package org.orgkeep.api.model;

import jakarta.validation.constraints.NotNull;

public record TwoFactorRequiredRequest(@NotNull Boolean required) { }
