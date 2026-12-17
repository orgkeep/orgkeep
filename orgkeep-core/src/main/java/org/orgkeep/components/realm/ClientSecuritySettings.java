package org.orgkeep.components.realm;

import org.keycloak.representations.idm.ClientRepresentation;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * What Orgkeep owns on the login client and on the orgkeep-api client: a public client (no secret) that only uses the
 * authorization code flow, with PKCE S256. The private-use redirect schemes of mobile apps are safe only because of the
 * PKCE, and a direct access grant would bypass the whole login (2FA included). One place for the list: used when the
 * clients are created, repaired at startup and updated by the realm owner.
 */
public final class ClientSecuritySettings {
    private static final String PKCE_ATTRIBUTE = "pkce.code.challenge.method";

    private ClientSecuritySettings() {
    }

    /**
     * Sets the security settings on the client, leaving everything else alone (other attributes included).
     *
     * @return true when something differed
     */
    public static boolean apply(ClientRepresentation client) {
        return apply(client, false);
    }

    /**
     * Same as {@link #apply(ClientRepresentation)}, but when {@code allowPasswordGrant} is true the direct access
     * grants setting is left as it is (the demo gets its tokens with the password grant).
     *
     * @return true when something differed
     */
    public static boolean apply(ClientRepresentation client, boolean allowPasswordGrant) {
        boolean changed = false;
        changed |= set(client.isPublicClient(), true, client::setPublicClient);
        changed |= set(client.isBearerOnly(), false, client::setBearerOnly);
        changed |= set(client.isStandardFlowEnabled(), true, client::setStandardFlowEnabled);
        changed |= set(client.isImplicitFlowEnabled(), false, client::setImplicitFlowEnabled);
        if (!allowPasswordGrant) {
            changed |= set(client.isDirectAccessGrantsEnabled(), false, client::setDirectAccessGrantsEnabled);
        }
        changed |= set(client.isServiceAccountsEnabled(), false, client::setServiceAccountsEnabled);

        Map<String, String> attributes = client.getAttributes() == null ? new HashMap<>() : new HashMap<>(client.getAttributes());
        boolean attributesChanged = !"S256".equals(attributes.put(PKCE_ATTRIBUTE, "S256"));
        client.setAttributes(attributes);
        return changed || attributesChanged;
    }

    private static <T> boolean set(T current, T wanted, Consumer<T> setter) {
        if (wanted.equals(current)) {
            return false;
        }
        setter.accept(wanted);
        return true;
    }
}
