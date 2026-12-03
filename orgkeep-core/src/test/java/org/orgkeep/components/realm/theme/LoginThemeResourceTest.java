package org.orgkeep.components.realm.theme;

import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.web.CurrentRealm;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.info.ThemeInfoRepresentation;
import org.mockito.Mockito;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Login theme of the login client: list of the themes installed on this Keycloak server, and get/set of the
 * current theme of the login client, as the realm owner picks it from the dashboard.
 * <p>
 * One realm for the whole class, with the login client created once (ensureDefaults, as the bootstrap does);
 * each test starts from no theme set (@AfterEach).
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LoginThemeResourceTest {
    private static final String BASE = "/api/admin/login-theme";

    @Inject RealmProvisioner realmProvisioner;
    @Inject Keycloak keycloak;
    @InjectMock CurrentRealm currentRealm;

    private TestRealm testRealm;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
        realmProvisioner.ensureDefaults(testRealm.name());
    }

    @BeforeEach
    void stubCurrentRealm() {
        Mockito.when(currentRealm.name()).thenReturn(testRealm.name());
    }

    @AfterEach
    void resetLoginClient() {
        // recreates the login client if a test removed it, and clears any theme a test set: the next test
        // starts from no theme, like the first one. An empty value, not an absent key: the Keycloak client update
        // keeps attributes left out of the map instead of removing them (unlike realm-level maps, see realm-bootstrap.md)
        realmProvisioner.ensureDefaults(testRealm.name());
        ClientRepresentation client = loginClient();
        Map<String, String> attributes = new HashMap<>(client.getAttributes());
        attributes.put("login_theme", "");
        client.setAttributes(attributes);
        testRealm.resource().clients().get(client.getId()).update(client);
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void installedListsTheLoginThemesOfTheServerSorted() {
        List<ThemeInfoRepresentation> loginThemes = keycloak.serverInfo().getInfo().getThemes().get("login");
        List<String> expected = loginThemes.stream().map(ThemeInfoRepresentation::getName).sorted().toList();

        List<String> actual = given().when().get(BASE + "/installed")
                .then().statusCode(200)
                .body("", equalTo(expected))
                .body("", hasItem("keycloak")) // Keycloak ships this theme by default, regardless of this server's setup
                .extract().body().jsonPath().getList(".", String.class);
        assertEquals(actual.stream().sorted().toList(), actual);
    }

    // get and put in the same test: no ordering assumption across tests on the shared login client
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void getReturnsNullWithoutAThemeThenPutSetsIt() {
        given().when().get(BASE)
                .then().statusCode(200)
                .body("theme", nullValue());

        given().contentType(ContentType.JSON).body(Map.of("theme", "keycloak"))
                .when().put(BASE)
                .then().statusCode(200)
                .body("theme", equalTo("keycloak"));

        given().when().get(BASE).then().statusCode(200).body("theme", equalTo("keycloak"));
        assertEquals("keycloak", loginClient().getAttributes().get("login_theme"));
    }

    // an unknown theme is accepted: Keycloak itself tolerates it and falls back to its default
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void anUnknownThemeIsAccepted() {
        given().contentType(ContentType.JSON).body(Map.of("theme", "does-not-exist"))
                .when().put(BASE)
                .then().statusCode(200)
                .body("theme", equalTo("does-not-exist"));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void blankThemeReturns400() {
        given().contentType(ContentType.JSON).body(Map.of("theme", "   "))
                .when().put(BASE)
                .then().statusCode(400);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void withoutALoginClientGetAndPutReturn404() {
        testRealm.resource().clients().get(loginClient().getId()).remove();

        given().when().get(BASE).then().statusCode(404);
        given().contentType(ContentType.JSON).body(Map.of("theme", "keycloak"))
                .when().put(BASE).then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void orgAdminGets403() {
        given().when().get(BASE).then().statusCode(403);
        given().when().get(BASE + "/installed").then().statusCode(403);
        given().contentType(ContentType.JSON).body(Map.of("theme", "keycloak"))
                .when().put(BASE).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-user")
    void orgUserGets403() {
        given().when().get(BASE).then().statusCode(403);
    }

    @Test
    void anonymousGets401() {
        given().when().get(BASE).then().statusCode(401);
    }

    private ClientRepresentation loginClient() {
        return testRealm.resource().clients().findByClientId(testRealm.name()).get(0);
    }
}
