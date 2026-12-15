package org.orgkeep.config;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Plain unit test: OrgkeepConfig is mocked, only the two optional URLs matter. */
class KeycloakUrlsTest {
    private static final String AUTH_SERVER_URL = "http://keycloak:8080/realms/acme";

    private static KeycloakUrls urls(String publicUrl, String adminUrl) {
        OrgkeepConfig config = mock(OrgkeepConfig.class);
        when(config.keycloakPublicUrl()).thenReturn(Optional.ofNullable(publicUrl));
        when(config.keycloakAdminUrl()).thenReturn(Optional.ofNullable(adminUrl));
        return new KeycloakUrls(config, AUTH_SERVER_URL);
    }

    @Test
    void consoleIsOnThePublicUrlByDefault() {
        assertEquals("https://login.example.com/admin/acme/console/",
                urls("https://login.example.com", null).console("acme"));
    }

    @Test
    void consoleFallsBackToTheBaseOfTheAuthServerUrl() {
        assertEquals("http://keycloak:8080/admin/acme/console/", urls(null, null).console("acme"));
    }

    @Test
    void consoleIsOnTheAdminUrlWhenSet() {
        KeycloakUrls urls = urls("https://login.example.com", "https://admin.example.com");

        assertEquals("https://admin.example.com/admin/acme/console/", urls.console("acme"));
    }

    @Test
    void trailingSlashOfTheAdminUrlIsIgnored() {
        assertEquals("https://admin.example.com/admin/acme/console/",
                urls("https://login.example.com", "https://admin.example.com/").console("acme"));
    }

    @Test
    void adminUrlDoesNotChangeTheIssuer() {
        assertEquals("https://login.example.com/realms/acme",
                urls("https://login.example.com", "https://admin.example.com").issuer("acme"));
    }
}
