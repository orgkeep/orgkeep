package org.orgkeep.api.model;

import java.util.List;

/**
 * The roles of the Keycloak client "realm-management" that Orgkeep gives, in ON_PREM, to the service account of its
 * admin client (orgkeep-admin) and to the realm role realm-owner: {@code realm-admin} minus impersonation and the
 * authorization roles (see docs/design/realm-bootstrap.md).
 * <p>
 * One set for both accounts, on purpose: the realm owner can read the secret of orgkeep-admin (view-clients), and a
 * service account reaches whatever realm-owner contains (it can map realm-owner to a user it creates), so each
 * account effectively holds the other's rights. Only removing a role from both removes it.
 * <p>
 * The list is static, not "the composites of realm-admin minus three": a role that a later Keycloak adds to
 * realm-admin is not granted silently. At each Keycloak upgrade, {@link #GRANTED} is compared with the composites of
 * realm-admin.
 */
public final class RealmManagementRoles {
    /** Client created by Keycloak in every realm, holding the roles of the admin console and API. */
    public static final String CLIENT_ID = "realm-management";
    /**
     * Composite of all the roles of realm-management, impersonation included. The client role, not to be confused
     * with the realm role {@link RealmRole#REALM_ADMIN}.
     */
    public static final String REALM_ADMIN = "realm-admin";

    /** The roles of realm-management given to both accounts. */
    public static final List<String> GRANTED = List.of(
            "manage-realm", "view-realm", "query-realms",
            "manage-clients", "view-clients", "query-clients", "create-client",
            "manage-users", "view-users", "query-users", "query-groups",
            "manage-identity-providers", "view-identity-providers",
            "manage-events", "view-events",
            "manage-organizations", "view-organizations", "query-organizations");

    /**
     * Roles of realm-admin that are not given: impersonation (a session as any user of any organisation), and the
     * authorization roles, which neither Orgkeep nor its model uses. The code removes every realm-management role
     * outside {@link #GRANTED}; this list is for documentation and tests.
     */
    public static final List<String> WITHHELD = List.of("impersonation", "manage-authorization", "view-authorization");

    private RealmManagementRoles() {
    }
}
