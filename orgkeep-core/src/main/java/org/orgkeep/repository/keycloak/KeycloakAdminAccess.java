package org.orgkeep.repository.keycloak;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.config.ConfigProvider;
import org.keycloak.admin.client.Keycloak;

/**
 * What the admin client of Orgkeep is allowed to do right now: does Keycloak give it a token at all?
 * Asked at startup, before the first real call, to tell "realm missing" from "wrong secret".
 */
@ApplicationScoped
@RequiredArgsConstructor
public class KeycloakAdminAccess {
    public enum Probe {
        OK,
        /** The token endpoint answered 404: the realm of the admin client does not exist. */
        REALM_NOT_FOUND,
        /** The token endpoint answered 401: wrong secret, or the client is deleted or disabled. */
        UNAUTHORIZED
    }

    private final Keycloak keycloak;

    /**
     * Asks Keycloak for a token of the admin client.
     * A connection failure or a 5xx status throws {@link KeycloakUnreachableException} (Keycloak not started yet,
     * or a proxy in front of it answering 502/503): the caller may retry it. Any other unexpected status is
     * rethrown as a plain {@link IllegalStateException}: retrying a configuration error only delays the message.
     */
    public Probe probe() {
        try {
            keycloak.tokenManager().getAccessToken();
            return Probe.OK;
        } catch (WebApplicationException e) {
            int status = e.getResponse().getStatus();
            if (status == Response.Status.NOT_FOUND.getStatusCode()) {
                return Probe.REALM_NOT_FOUND;
            }
            if (status == Response.Status.UNAUTHORIZED.getStatusCode()) {
                return Probe.UNAUTHORIZED;
            }
            if (status >= 500) {
                throw new KeycloakUnreachableException(unreachableMessage(e), e);
            }
            throw new IllegalStateException(unreachableMessage(e), e);
        } catch (RuntimeException e) {
            throw new KeycloakUnreachableException(unreachableMessage(e), e);
        }
    }

    /** Server URL of the admin client: Keycloak for the admin API (an internal URL in Docker). */
    public String serverUrl() {
        return property("server-url", "");
    }

    /** Realm the admin client logs in to: the managed realm, or master when the runtime client is an admin of master. */
    public String realm() {
        return property("realm", "master");
    }

    public String clientId() {
        return property("client-id", "admin-cli");
    }

    private String unreachableMessage(RuntimeException cause) {
        return "Cannot get a token from Keycloak at %s (realm '%s', client '%s'): %s"
                .formatted(serverUrl(), realm(), clientId(), cause.getMessage());
    }

    private static String property(String name, String defaultValue) {
        return ConfigProvider.getConfig()
                .getOptionalValue("quarkus.keycloak.admin-client." + name, String.class)
                .orElse(defaultValue);
    }
}
