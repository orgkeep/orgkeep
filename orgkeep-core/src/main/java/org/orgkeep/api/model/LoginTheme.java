package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * Current login theme of the login client, as the realm owner set it.
 *
 * @param theme the name of the theme, null when none is set (the realm's own login theme applies, Keycloak's own
 *     by default)
 */
public record LoginTheme(@Schema(nullable = true) String theme) { }
