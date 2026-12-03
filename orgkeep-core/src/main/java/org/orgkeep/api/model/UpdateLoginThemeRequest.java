package org.orgkeep.api.model;

import jakarta.validation.constraints.NotBlank;

/**
 * Sets the login theme of the login client. The theme is not checked against the themes installed on the
 * server: Keycloak itself tolerates an unknown theme and falls back to its default one.
 */
public record UpdateLoginThemeRequest(@NotBlank String theme) { }
