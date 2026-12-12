package org.orgkeep.components.realm.login;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.orgkeep.api.LoginClientService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.model.UpdateLoginClientRequest;
import org.orgkeep.fixtures.TestRealm;

import java.util.List;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;

/**
 * Keycloak itself accepts the app redirect URIs the core lets through: an authorization request and a logout with a
 * registered URI start, an unregistered one is refused. The core rule is only worth something if the server agrees.
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MobileRedirectUriTest {
    @Inject RealmProvisioner realmProvisioner;
    @Inject LoginClientService loginClientService;

    @ConfigProperty(name = "quarkus.keycloak.admin-client.server-url")
    String keycloakUrl;

    private TestRealm testRealm;
    private String openIdConnect;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
        realmProvisioner.ensureDefaults(testRealm.name());
        loginClientService.update(testRealm.name(), new UpdateLoginClientRequest(
                List.of("com.example.app:/callback", "com.example.app://callback"),
                List.of("com.example.app:/logout"),
                List.of()));
        openIdConnect = keycloakUrl + "/realms/" + testRealm.name() + "/protocol/openid-connect";
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    @Test
    void registeredAppRedirectUrisStartTheLogin() {
        assertAuthStatus("com.example.app:/callback", 200);
        assertAuthStatus("com.example.app://callback", 200);
    }

    @Test
    void unregisteredAppRedirectUriIsRefused() {
        assertAuthStatus("com.evil.app:/callback", 400);
    }

    @Test
    void authorizationRequestWithoutCodeChallengeIsRefused() {
        // PKCE is required on the login client: the scheme of an app cannot be hijacked to redeem a code
        // not a login form: Keycloak sends the error to the registered app URI
        given().redirects().follow(false)
                .queryParam("client_id", testRealm.name())
                .queryParam("response_type", "code")
                .queryParam("scope", "openid")
                .queryParam("redirect_uri", "com.example.app:/callback")
                .get(openIdConnect + "/auth")
                .then().statusCode(302)
                .header("Location", startsWith("com.example.app:/callback?error=invalid_request"))
                .header("Location", containsString("code_challenge_method"));
    }

    @Test
    void registeredAppPostLogoutRedirectUriIsAccepted() {
        // no session to end: Keycloak sends the browser straight to the registered URI
        given().redirects().follow(false)
                .queryParam("client_id", testRealm.name())
                .queryParam("post_logout_redirect_uri", "com.example.app:/logout")
                .get(openIdConnect + "/logout")
                .then().statusCode(302).header("Location", startsWith("com.example.app:/logout"));
        assertLogoutStatus("com.evil.app:/logout", 400);
    }

    private void assertAuthStatus(String redirectUri, int status) {
        given().redirects().follow(false)
                .queryParam("client_id", testRealm.name())
                .queryParam("response_type", "code")
                .queryParam("scope", "openid")
                .queryParam("redirect_uri", redirectUri)
                .queryParam("code_challenge", "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")
                .queryParam("code_challenge_method", "S256")
                .get(openIdConnect + "/auth")
                .then().statusCode(status);
    }

    private void assertLogoutStatus(String postLogoutRedirectUri, int status) {
        given().redirects().follow(false)
                .queryParam("client_id", testRealm.name())
                .queryParam("post_logout_redirect_uri", postLogoutRedirectUri)
                .get(openIdConnect + "/logout")
                .then().statusCode(status);
    }
}
