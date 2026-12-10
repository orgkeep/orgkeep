package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import java.util.List;

/**
 * A service account of an organisation: a confidential Keycloak client using the client credentials grant.
 *
 * @param name            name in the organisation, a slug
 * @param clientId        the client id the application authenticates with, e.g. "org-acme.billing"
 * @param userId          id of the service-account user of the client: what a reserved catalog role is granted to
 * @param description     optional
 * @param enabled         false: no new token is issued
 * @param defaultCatalogs catalogs in every token of the service account; the others are asked with the scope parameter
 * @param teams           names of the teams (user groups of the org) it is a member of, sorted: what gives it its products
 * @param suspension      set by the realm owner only, null when the account is not suspended. suspendedBy is
 *                        null for an org admin (see SuspensionViews)
 * @param accountId       set by the realm owner only, null when none is set. Blanked for any other caller
 *                        (see SuspensionViews): the realm owner's reference for its customer's account
 */
public record ServiceAccount(
    String name,
    String clientId,
    String userId,
    @Schema(nullable = true) String description,
    boolean enabled,
    List<String> defaultCatalogs,
    List<String> teams,
    @Schema(nullable = true) Suspension suspension,
    @Schema(nullable = true) String accountId){ }
