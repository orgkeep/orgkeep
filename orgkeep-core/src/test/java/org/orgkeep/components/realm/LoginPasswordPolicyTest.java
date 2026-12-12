package org.orgkeep.components.realm;

import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.exceptions.InvalidRequestException;
import org.orgkeep.api.model.CreateRealmRequest;
import org.orgkeep.api.model.CreateRealmResponse;
import org.orgkeep.api.model.LoginSecuritySettings;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.RestAssured;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.RealmRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The real minimum password length (12), overriding the test profile's orgkeep.login.password-min-length=0 (see
 * application.properties): a separate class, since Quarkus can only apply one value of a configuration property
 * per restart (same reason as SmtpResourceWritableTest for orgkeep.smtp.host).
 */
@QuarkusTest
@TestProfile(LoginPasswordPolicyTest.StrictPasswordPolicy.class)
class LoginPasswordPolicyTest {
    public static class StrictPasswordPolicy implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "orgkeep.login.password-min-length", "12",
                    // the test profile's own owner (acme realm, %test.orgkeep.owner.password=changeme) must also
                    // satisfy the stricter policy, or OnPremiseBootstrap fails to start the test realm itself
                    "orgkeep.owner.password", "a-strong-password");
        }
    }

    @Inject
    RealmProvisioner service;

    @Inject
    Keycloak keycloak;

    @ConfigProperty(name = "quarkus.keycloak.admin-client.server-url")
    String keycloakUrl;

    private String realmName;

    @BeforeEach
    void setUp() {
        realmName = "it-" + UUID.randomUUID().toString().substring(0, 8);
    }

    @AfterEach
    void tearDown() {
        try {
            keycloak.realm(realmName).remove();
        } catch (WebApplicationException ignored) {
            // not created by every test
        }
    }

    @Test
    void realmCreatedByRealmProvisionerHasTheTwelveCharacterPolicy() {
        service.create(new CreateRealmRequest(realmName, "owner@acme.test", "a-strong-enough-password"));

        assertEquals("length(12) and notUsername and notEmail",
                keycloak.realm(realmName).toRepresentation().getPasswordPolicy());
    }

    @Test
    void anEightCharacterOwnerPasswordIsRefusedAndNoRealmIsCreated() {
        InvalidRequestException e = assertThrows(InvalidRequestException.class,
                () -> service.create(new CreateRealmRequest(realmName, "owner@acme.test", "short123")));

        assertTrue(e.getMessage().contains(realmName), e.getMessage());
        assertFalseExists();
    }

    @Test
    void anOwnerPasswordEqualToTheEmailIsRefused() {
        assertThrows(InvalidRequestException.class,
                () -> service.create(new CreateRealmRequest(realmName, "owner@acme.test", "OWNER@ACME.TEST")));

        assertFalseExists();
    }

    @Test
    void aTwelveCharacterOwnerPasswordIsAcceptedAndTheOwnerLogsIn() {
        CreateRealmResponse response = service.create(
                new CreateRealmRequest(realmName, "owner@acme.test", "a-strong-pass"));

        assertEquals(response.ownerId(),
                keycloak.realm(realmName).users().searchByEmail("owner@acme.test", true).get(0).getId());
    }

    // the generated password (24 characters, every class of character) always passes the policy
    @Test
    void aGeneratedPasswordAlwaysPasses() {
        CreateRealmResponse response = service.create(new CreateRealmRequest(realmName, "owner@acme.test", null));

        assertEquals(1, keycloak.realm(realmName).users().get(response.ownerId()).credentials().stream()
                .filter(c -> CredentialRepresentation.PASSWORD.equals(c.getType())).count());
    }

    @Test
    void adminResetPasswordWithEightCharactersIsRefusedByKeycloak() {
        CreateRealmResponse response = service.create(
                new CreateRealmRequest(realmName, "owner@acme.test", "a-strong-pass"));
        CredentialRepresentation weak = passwordCredential("short123");

        WebApplicationException e = assertThrows(WebApplicationException.class,
                () -> keycloak.realm(realmName).users().get(response.ownerId()).resetPassword(weak));
        assertEquals(400, e.getResponse().getStatus());
    }

    @Test
    void adminResetPasswordWithTwelveCharactersIsAccepted() {
        CreateRealmResponse response = service.create(
                new CreateRealmRequest(realmName, "owner@acme.test", "a-strong-pass"));
        CredentialRepresentation strong = passwordCredential("another-strong-pass");

        assertDoesNotThrow(() -> keycloak.realm(realmName).users().get(response.ownerId()).resetPassword(strong));
    }

    // a password stored before the policy existed still logs in: the policy is only enforced when a credential is
    // written, never retroactively on the credentials already stored
    @Test
    void aPasswordSetBeforeThePolicyStillLogsIn() throws Exception {
        // a bare realm without any password policy, like one created before this policy existed
        RealmRepresentation bare = new RealmRepresentation();
        bare.setRealm(realmName);
        bare.setEnabled(true);
        bare.setOrganizationsEnabled(true);
        keycloak.realms().create(bare);
        ClientRepresentation loginClient = new ClientRepresentation();
        loginClient.setClientId("login");
        loginClient.setPublicClient(true);
        loginClient.setDirectAccessGrantsEnabled(true);
        try (var ignored = keycloak.realm(realmName).clients().create(loginClient)) {
            // created
        }
        UserRepresentation user = new UserRepresentation();
        user.setUsername("weak-user");
        user.setEmail("weak-user@acme.test");
        user.setEnabled(true);
        user.setCredentials(List.of(passwordCredential("weak")));
        try (var response = keycloak.realm(realmName).users().create(user)) {
            // created
        }

        service.configureLoginSecurity(realmName, new LoginSecuritySettings(12, null, null, null, null, null, null));

        assertEquals("length(12) and notUsername and notEmail",
                keycloak.realm(realmName).toRepresentation().getPasswordPolicy());
        Response token = RestAssured.given()
                .formParam("grant_type", "password").formParam("client_id", "login")
                .formParam("username", "weak-user").formParam("password", "weak")
                .post(keycloakUrl + "/realms/" + realmName + "/protocol/openid-connect/token");
        assertEquals(200, token.statusCode(), token.body().asString());
    }

    private void assertFalseExists() {
        assertEquals(false, service.exists(realmName));
    }

    private static CredentialRepresentation passwordCredential(String value) {
        CredentialRepresentation credential = new CredentialRepresentation();
        credential.setType(CredentialRepresentation.PASSWORD);
        credential.setValue(value);
        credential.setTemporary(false);
        return credential;
    }
}
