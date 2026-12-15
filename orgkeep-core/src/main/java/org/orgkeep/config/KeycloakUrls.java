package org.orgkeep.config;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * URLs of Keycloak as the browsers and the applications of the realm owner see it, to show them to the realm owner.
 * Not the URL the core calls: in Docker, that one is internal (http://keycloak:8080).
 */
@ApplicationScoped
public class KeycloakUrls {
    private static final String REALMS = "/realms/";

    private final OrgkeepConfig config;

    // the realm URL of the OIDC tenant: <keycloak>/realms/<realm>
    private final String authServerUrl;

    public KeycloakUrls(OrgkeepConfig config, @ConfigProperty(name = "quarkus.oidc.auth-server-url") String authServerUrl) {
        this.config = config;
        this.authServerUrl = authServerUrl;
    }

    /** orgkeep.keycloak-public-url, or else the base of quarkus.oidc.auth-server-url (fine in dev, internal in Docker). */
    public String publicUrl() {
        String url = config.keycloakPublicUrl().orElseGet(() -> {
            int realms = authServerUrl.indexOf(REALMS);
            return realms < 0 ? authServerUrl : authServerUrl.substring(0, realms);
        });
        return withoutTrailingSlash(url);
    }

    private static String withoutTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    /** orgkeep.keycloak-admin-url (the console's own hostname), or else the public URL. */
    public String adminUrl() {
        return config.keycloakAdminUrl().map(KeycloakUrls::withoutTrailingSlash).orElseGet(this::publicUrl);
    }

    /** The "iss" claim of the tokens of the realm, also the base of its OpenID discovery document. */
    public String issuer(String realm) {
        return publicUrl() + REALMS + realm;
    }

    /** The token introspection endpoint of the realm (RFC 7662), called by the APIs of the realm owner. */
    public String introspection(String realm) {
        return issuer(realm) + "/protocol/openid-connect/token/introspect";
    }

    /** The token endpoint of the realm, where the service accounts get their tokens (client credentials). */
    public String token(String realm) {
        return issuer(realm) + "/protocol/openid-connect/token";
    }

    /** The admin console of the realm: a realm owner logs in there with their own account. */
    public String console(String realm) {
        return adminUrl() + "/admin/" + realm + "/console/";
    }
}
