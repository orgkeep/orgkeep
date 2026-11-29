package org.orgkeep.api.model;

/**
 * The holder of an account id, found by {@code GET /admin/accounts/{accountId}}.
 *
 * @param organisation  never null: a holder in no organisation answers 404 like an unknown value (Orgkeep clears
 *                      the value when a user leaves its org)
 * @param userId        Keycloak id of the holder (a person or a service-account user)
 * @param serviceAccount the name of the service account, null for a person
 */
public record AccountLookup(String accountId, String organisation, String userId, String serviceAccount) { }
