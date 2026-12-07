package org.orgkeep.components.organisation.twofactor;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.mockito.InjectSpy;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.ClaimType;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.vertx.core.eventbus.EventBus;
import io.vertx.core.eventbus.MessageConsumer;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.RealmRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.Mockito;
import org.orgkeep.api.AccountSuspensionService;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.ServiceAccountService;
import org.orgkeep.api.TwoFactorService;
import org.orgkeep.api.events.TwoFactorEnrolled;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateServiceAccountRequest;
import org.orgkeep.components.realm.twofactor.TwoFactorRealmSetup;
import org.orgkeep.fixtures.BrowserLogin;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.repository.keycloak.KeycloakUsers;
import org.orgkeep.web.CurrentRealm;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.stream.Collectors;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

/**
 * Voluntary enrolment of a member's authenticator app by the realm owner's backend: POST (start) and PUT (confirm)
 * on /admin/members/{userId}/two-factor/totp. The caller is the realm owner (the backend's orgkeep-api client); the
 * codes are computed here from the secret, the way an authenticator app does. One realm for the class, members named
 * after the test that needs them.
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TotpEnrolmentTest {
    private static final String ORG = "enrol-acme";
    private static final String URL = "/api/admin/members/{userId}/two-factor/totp";

    @Inject RealmProvisioner realmProvisioner;
    @Inject TwoFactorRealmSetup setup;
    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject ServiceAccountService serviceAccountService;
    @Inject AccountSuspensionService suspensionService;
    @Inject TwoFactorService twoFactorService;
    @Inject EventBus eventBus;
    @InjectMock CurrentRealm currentRealm;
    @InjectSpy KeycloakUsers users;

    private TestRealm testRealm;
    private String realm;
    private BrowserLogin browser;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
        realm = testRealm.name();
        realmProvisioner.ensureDefaults(realm);
        setup.setup(realm);
        testRealm.declareSuspensionAttributes();
        testRealm.declareAccountIdAttribute();
        browser = new BrowserLogin(testRealm, realm);
        browser.allowRedirects();
        orgService.create(realm, new CreateOrgRequest(ORG, Set.of(), null, null));
    }

    @BeforeEach
    void stubCurrentRealm() {
        Mockito.when(currentRealm.name()).thenReturn(realm);
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    @Test
    @TestSecurity(user = "backend", roles = "realm-owner")
    @OidcSecurity(claims = @Claim(key = "sub", value = "backend-id"))
    void startThenConfirmStoresOneAuthenticatorThatWorksAtLogin() throws Exception {
        String claire = member(ORG, "claire");

        Response start = start(claire);
        start.then().statusCode(200)
                .body("secret", org.hamcrest.Matchers.matchesPattern("[A-Za-z0-9]{20}"))
                .body("otpauthUri", startsWith("otpauth://totp/" + realm + ":claire%40" + ORG + ".test?secret="))
                .body("otpauthUri", containsString("&digits=6&algorithm=SHA1&issuer=" + realm + "&period=30"))
                .body("algorithm", equalTo("SHA1")).body("digits", equalTo(6)).body("period", equalTo(30));
        String secret = start.jsonPath().getString("secret");
        // the URI carries the Base32 of the secret's bytes
        assertTrue(start.jsonPath().getString("otpauthUri").contains("secret=" + Totp.base32(secret)));
        // nothing is written by the start
        assertEquals(List.of(), otpCredentials(claire));

        confirm(claire, secret, code(secret), "My phone").then().statusCode(204);

        List<CredentialRepresentation> otps = otpCredentials(claire);
        assertEquals(1, otps.size());
        assertEquals("My phone", otps.get(0).getUserLabel());
        // the password is untouched, the member is now challenged and the code of that secret is accepted
        browser.knowSecret(email("claire", ORG), secret);
        assertEquals("CHALLENGED", browser.login(email("claire", ORG)).stage());
    }

    @Test
    @TestSecurity(user = "backend", roles = "realm-owner")
    @OidcSecurity(claims = @Claim(key = "sub", value = "backend-id"))
    void theLabelDefaultsToAuthenticator() {
        String dave = member(ORG, "dave");
        String secret = start(dave).jsonPath().getString("secret");

        confirm(dave, secret, code(secret), null).then().statusCode(204);

        assertEquals("Authenticator", otpCredentials(dave).get(0).getUserLabel());
    }

    @Test
    @TestSecurity(user = "backend", roles = "realm-owner")
    @OidcSecurity(claims = @Claim(key = "sub", value = "backend-id"))
    void theRestOfTheUserIsLeftAsItWas() {
        String erin = member(ORG, "erin");
        UserRepresentation prepared = user(erin);
        prepared.setRequiredActions(List.of("UPDATE_PASSWORD"));
        prepared.setAttributes(Map.of("account-id", List.of("C-42")));
        testRealm.resource().users().get(erin).update(prepared);
        suspensionService.suspendMember(realm, ORG, erin, "unpaid", "boss-id");
        UserRepresentation before = user(erin);
        Set<String> groupsBefore = testRealm.groupPaths(erin);
        String secret = start(erin).jsonPath().getString("secret");

        confirm(erin, secret, code(secret), null).then().statusCode(204);

        UserRepresentation after = user(erin);
        assertEquals(before.getAttributes(), after.getAttributes());
        assertEquals(before.isEnabled(), after.isEnabled());
        assertEquals(before.isEmailVerified(), after.isEmailVerified());
        assertEquals(before.getRequiredActions(), after.getRequiredActions());
        assertEquals(before.getUsername(), after.getUsername());
        assertEquals(before.getFirstName(), after.getFirstName());
        assertEquals(groupsBefore, testRealm.groupPaths(erin));
        assertEquals(List.of(ORG), testRealm.resource().organizations().members().getOrganizations(erin).stream()
                .map(org -> org.getName()).toList());
        assertEquals(1, otpCredentials(erin).size());
        assertTrue(testRealm.resource().users().get(erin).credentials().stream()
                .anyMatch(credential -> "password".equals(credential.getType())));
    }

    @Test
    @TestSecurity(user = "backend", roles = "realm-owner")
    @OidcSecurity(claims = @Claim(key = "email", value = "backend@example.test"))
    void confirmWithATokenWithoutSubjectGets401() {
        String noor = member(ORG, "noor");
        // nothing is stored: the guard comes before the service
        confirm(noor, "A".repeat(20), "123456", null).then().statusCode(401);
        assertTrue(otpCredentials(noor).isEmpty());
    }

    @Test
    @TestSecurity(user = "backend", roles = "realm-owner")
    @OidcSecurity(claims = @Claim(key = "sub", value = "backend-id"))
    void aMemberOfAnOrganisationThatRequiresASecondFactorIsRefused() {
        for (String mode : List.of("required", "enforced", "all")) {
            String org = "enrol-" + mode;
            orgService.create(realm, new CreateOrgRequest(org, Set.of(), null, null));
            String frank = member(org, "frank-" + mode);
            String secret = start(frank).jsonPath().getString("secret");
            switch (mode) {
                case "required" -> twoFactorService.setRequired(realm, org, true, null, false);
                case "enforced" -> twoFactorService.setEnforced(realm, org, true, null);
                default -> twoFactorService.setAllOrganisations(realm, true, null);
            }

            start(frank).then().statusCode(409).body("message", containsString("requires a second factor"));
            confirm(frank, secret, code(secret), null).then().statusCode(409);
            assertEquals(List.of(), otpCredentials(frank), mode);

            if (mode.equals("all")) {
                twoFactorService.setAllOrganisations(realm, false, null);
            }
        }
    }

    @Test
    @TestSecurity(user = "backend", roles = "realm-owner")
    @OidcSecurity(claims = @Claim(key = "sub", value = "backend-id"))
    void aWrongCodeAndMalformedBodiesAreRefusedAndNothingIsWritten() {
        String gina = member(ORG, "gina");
        String secret = start(gina).jsonPath().getString("secret");
        String wrong = code(secret).equals("000000") ? "000001" : "000000";

        confirm(gina, secret, wrong, null).then().statusCode(400).body("message", equalTo("Invalid code"));
        confirm(gina, "short", code(secret), null).then().statusCode(400);
        confirm(gina, secret, "12ab", null).then().statusCode(400);
        confirm(gina, secret, "1234567890", null).then().statusCode(400);
        given().contentType(ContentType.JSON).body("{}").put(URL, gina).then().statusCode(400);

        assertEquals(List.of(), otpCredentials(gina));
    }

    @Test
    @TestSecurity(user = "backend", roles = "realm-owner")
    @OidcSecurity(claims = @Claim(key = "sub", value = "backend-id"))
    void aMemberWhoAlreadyHasAnAuthenticatorIsRefusedOnStartAndOnConfirm() {
        String hugo = member(ORG, "hugo");
        String secret = start(hugo).jsonPath().getString("secret");
        confirm(hugo, secret, code(secret), null).then().statusCode(204);

        start(hugo).then().statusCode(409).body("message", containsString("reset it first"));
        confirm(hugo, secret, code(secret), null).then().statusCode(409);
        assertEquals(1, otpCredentials(hugo).size());
    }

    @Test
    @TestSecurity(user = "backend", roles = "realm-owner")
    @OidcSecurity(claims = @Claim(key = "sub", value = "backend-id"))
    void aRealmWithAHotpPolicyIsRefused() {
        String ivy = member(ORG, "ivy");
        RealmRepresentation representation = testRealm.resource().toRepresentation();
        representation.setOtpPolicyType("hotp");
        testRealm.resource().update(representation);
        try {
            start(ivy).then().statusCode(409).body("message", containsString("TOTP"));
            confirm(ivy, "abcdefghijklmnopqrst", "123456", null).then().statusCode(409);
        } finally {
            representation.setOtpPolicyType("totp");
            testRealm.resource().update(representation);
        }
    }

    @Test
    @TestSecurity(user = "backend", roles = "realm-owner")
    @OidcSecurity(claims = @Claim(key = "sub", value = "backend-id"))
    void aServiceAccountAUserOfNoOrganisationAndAnUnknownUserAreNotFound() {
        String serviceAccount = serviceAccountService
                .create(realm, ORG, new CreateServiceAccountRequest("batch", null, null)).serviceAccount().userId();
        String loner = testRealm.createUser(BrowserLogin.user("loner@nowhere.test"));

        for (String id : List.of(serviceAccount, loner, "00000000-0000-0000-0000-000000000000")) {
            start(id).then().statusCode(404);
            confirm(id, "abcdefghijklmnopqrst", "123456", null).then().statusCode(404);
        }
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    @OidcSecurity(claims = @Claim(key = "sub", value = "alice-id"))
    void anOrgAdminGets403() {
        String jack = member(ORG, "jack");

        start(jack).then().statusCode(403);
        confirm(jack, "abcdefghijklmnopqrst", "123456", null).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "backend", roles = "realm-owner")
    @OidcSecurity(claims = @Claim(key = "lightweight", value = "true", type = ClaimType.BOOLEAN))
    void aLightweightTokenGets401() {
        String kim = member(ORG, "kim");

        start(kim).then().statusCode(401);
        confirm(kim, "abcdefghijklmnopqrst", "123456", null).then().statusCode(401);
    }

    @Test
    void anonymousGets401() {
        given().when().post(URL, "any").then().statusCode(401);
    }

    @Test
    @TestSecurity(user = "backend", roles = "realm-owner")
    @OidcSecurity(claims = @Claim(key = "sub", value = "backend-id"))
    void anAuthenticatorAddedMeanwhileByKeycloakWinsAndTheOneJustStoredIsRemoved() {
        String lena = member(ORG, "lena");
        String secret = start(lena).jsonPath().getString("secret");
        // Keycloak's own enrolment page finishes between the write and the re-read
        Mockito.doAnswer(invocation -> {
            invocation.callRealMethod();
            UserRepresentation other = user(lena);
            other.setCredentials(List.of(TotpEnrolmentServiceImpl.otpCredential("from-keycloak-page",
                    "zyxwvutsrqponmlkjihg", "HmacSHA1", 6, 30)));
            testRealm.resource().users().get(lena).update(other);
            return null;
        }).when(users).storeCredential(eq(realm), eq(lena), any());

        confirm(lena, secret, code(secret), null).then().statusCode(409);

        List<CredentialRepresentation> otps = otpCredentials(lena);
        assertEquals(1, otps.size());
        assertEquals("from-keycloak-page", otps.get(0).getUserLabel());
    }

    @Test
    @TestSecurity(user = "backend", roles = "realm-owner")
    @OidcSecurity(claims = @Claim(key = "sub", value = "backend-id"))
    void theSecretIsNeverLoggedNorPublished() throws Exception {
        String mona = member(ORG, "mona");
        String secret = start(mona).jsonPath().getString("secret");
        StringBuilder logged = new StringBuilder();
        Handler handler = new Handler() {
            @Override public void publish(LogRecord record) {
                logged.append(record.getMessage()).append(' ');
                if (record.getParameters() != null) {
                    for (Object parameter : record.getParameters()) {
                        logged.append(parameter).append(' ');
                    }
                }
            }
            @Override public void flush() { }
            @Override public void close() { }
        };
        java.util.logging.Logger root = java.util.logging.Logger.getLogger("");
        BlockingQueue<TwoFactorEnrolled> events = new LinkedBlockingQueue<>();
        MessageConsumer<TwoFactorEnrolled> consumer =
                eventBus.consumer(TwoFactorEnrolled.ADDRESS, message -> events.offer(message.body()));
        root.addHandler(handler);
        try {
            String code = code(secret);
            confirm(mona, secret, code, "private label").then().statusCode(204);

            TwoFactorEnrolled event = events.poll(5, TimeUnit.SECONDS);
            assertNotNull(event);
            assertEquals(new TwoFactorEnrolled(realm, mona, "backend-id"), event);
            String all = logged.toString() + event;
            assertFalse(all.contains(secret), "the secret must not be logged");
            assertFalse(all.contains(Totp.base32(secret)));
            assertFalse(all.contains("private label"));
        } finally {
            root.removeHandler(handler);
            consumer.unregister();
        }
    }

    // ---- helpers

    private static String email(String username, String org) {
        return username + "@" + org + ".test";
    }

    private Response start(String userId) {
        return given().when().post(URL, userId);
    }

    private Response confirm(String userId, String secret, String code, String label) {
        Map<String, String> body = new java.util.HashMap<>();
        body.put("secret", secret);
        body.put("code", code);
        if (label != null) {
            body.put("label", label);
        }
        return given().contentType(ContentType.JSON).body(body).when().put(URL, userId);
    }

    private static String code(String secret) {
        return Totp.code(secret, "HmacSHA1", 6, System.currentTimeMillis() / 1000 / 30);
    }

    private String member(String org, String username) {
        UserRepresentation user = BrowserLogin.user(email(username, org));
        testRealm.createUser(user);
        return memberService.add(realm, org, new AddMemberRequest(user.getEmail(), username, "Test")).id();
    }

    private List<CredentialRepresentation> otpCredentials(String userId) {
        return testRealm.resource().users().get(userId).credentials().stream()
                .filter(credential -> "otp".equals(credential.getType()))
                .collect(Collectors.toList());
    }

    private UserRepresentation user(String userId) {
        return testRealm.resource().users().get(userId).toRepresentation();
    }
}
