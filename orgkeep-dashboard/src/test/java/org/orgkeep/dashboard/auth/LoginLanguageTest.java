package org.orgkeep.dashboard.auth;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The language chosen in the dashboard reaches Keycloak's login page: the front calls
 * {@code /api/auth/login?ui_locales=fr}, Quarkus forwards that parameter (and only that one) to the authorization
 * request, and the realm (created with internationalisation on) honours it. Against the real Keycloak of Dev Services.
 */
@QuarkusTest
class LoginLanguageTest {

    private static String loginLocation(String query) {
        return given().redirects().follow(false)
                .when().get("/api/auth/login" + query)
                .then().statusCode(302)
                .extract().header("Location");
    }

    // the login page Keycloak serves for an authorization request, as a browser with this Accept-Language would see it
    private static String loginPage(String location, String acceptLanguage) {
        // the Location is already URL-encoded: RestAssured must not encode it again
        return given().redirects().follow(false).urlEncodingEnabled(false)
                .header("Accept-Language", acceptLanguage)
                .when().get(location)
                .then().statusCode(200)
                .extract().asString();
    }

    @Test
    void forwardsTheLanguageToKeycloak() {
        String location = loginLocation("?ui_locales=fr");

        assertTrue(location.contains("ui_locales=fr"), location);
        assertTrue(location.contains("code_challenge_method=S256"), location);
    }

    @Test
    void sendsNoLanguageWhenNoneIsChosen() {
        assertFalse(loginLocation("").contains("ui_locales"));
    }

    // a crafted link adds nothing else to the authorization request
    @Test
    void forwardsOnlyTheLanguage() {
        String location = loginLocation("?ui_locales=fr&prompt=none&login_hint=x");

        assertTrue(location.contains("ui_locales=fr"), location);
        assertFalse(location.contains("prompt="), location);
        assertFalse(location.contains("login_hint="), location);
    }

    // end to end: the realm has internationalisation on, so ui_locales wins over the browser's Accept-Language
    @Test
    void keycloakShowsItsLoginPageInTheChosenLanguage() {
        String french = loginPage(loginLocation("?ui_locales=fr"), "en");
        String english = loginPage(loginLocation(""), "en");

        assertTrue(french.contains("lang=\"fr\""), "expected a French login page");
        assertTrue(english.contains("lang=\"en\""), "expected an English login page");
    }
}
