package org.orgkeep.api.model;

import jakarta.validation.constraints.NotNull;

public record TwoFactorEnforcedRequest(@NotNull Boolean enforced) { }
