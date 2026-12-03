package org.orgkeep.api;

import java.util.List;

/**
 * Login theme shown on the login pages of the login client (clientId = realm name), the one every user of every
 * organisation logs in through, picked by the realm owner among the themes installed on this Keycloak server. This
 * is the realm owner's own branding, not Orgkeep's: white label only requires that nothing here reveal Orgkeep.
 */
public interface LoginThemeService {
    /** Names of the login themes installed on this Keycloak server, sorted. */
    List<String> listInstalled();

    /**
     * Current login theme of the login client, null when none is set (the realm's own login theme applies,
     * Keycloak's own by default).
     *
     * @throws org.orgkeep.api.exceptions.LoginClientNotFoundException if the realm has no login client
     */
    String getTheme(String realm);

    /**
     * Sets the login theme of the login client. Not checked against {@link #listInstalled()}: Keycloak itself
     * tolerates an unknown theme and falls back to its default one.
     *
     * @throws org.orgkeep.api.exceptions.LoginClientNotFoundException if the realm has no login client
     */
    String setTheme(String realm, String theme);
}
