package org.orgkeep.components.organisation.member;

import org.orgkeep.api.AccountSuspensionService;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.ServiceAccountService;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.exceptions.ResourceBusyException;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateServiceAccountRequest;
import org.orgkeep.api.model.LoginSecuritySettings;
import org.orgkeep.api.model.OrgClients;
import org.orgkeep.api.model.SmtpSettings;
import org.orgkeep.components.organisation.member.invitation.InvitationMailer;
import org.orgkeep.components.organisation.suspension.SuspensionAttributes;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import org.orgkeep.web.CurrentRealm;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.mockito.InjectSpy;
import io.quarkus.test.security.TestSecurity;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.Mockito;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static io.restassured.RestAssured.given;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * An org admin reads and clears the lockout of a member after repeated wrong passwords. Brute force is configured
 * with maxFailures=1 (RealmProvisioner.configureLoginSecurity) so a single wrong password locks the account at
 * once: no need to chain fast attempts and trigger Keycloak's quick-login check (a second failure within one
 * second locks the account for 60 seconds and is not itself counted, which would make the failure count used by
 * the other tests unpredictable).
 * <p>
 * REST for security and status codes; the service for the order of the checks (#30's MemberStatusTest and
 * SuspensionsResourceTest follow the same shape).
 */
@Slf4j
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MemberLockoutTest {
    private static final String ORG = "acme";
    private static final String PASSWORD = "password";
    private static final String URL = "/api/organisations/{org}/members/{userId}/lockout";

    @Inject RealmProvisioner realmProvisioner;
    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject ServiceAccountService serviceAccountService;
    @Inject AccountSuspensionService suspensionService;
    @InjectMock CurrentRealm currentRealm;
    @InjectSpy KeycloakOrgs orgs;

    // the Mailpit API as seen from the test (host port), Keycloak sends to mailpit:1025 inside the Docker network
    private static final String MAILPIT_API = "http://localhost:8025/api/v1";

    @ConfigProperty(name = "quarkus.keycloak.admin-client.server-url")
    String keycloakUrl;

    private TestRealm testRealm;
    private String ownerId;
    private String paulId;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
    }

    @BeforeEach
    void setUpFixture() {
        Mockito.when(currentRealm.name()).thenReturn(testRealm.name());
        realmProvisioner.ensureDefaults(testRealm.name());
        // maxFailures=1: one wrong password is enough to lock the account, the rest kept at Keycloak's defaults.
        // resetPasswordAllowed=true: the bare realm of TestRealm.create() has it false, and forgotPasswordClearsTheLockout needs the link
        realmProvisioner.configureLoginSecurity(testRealm.name(),
                new LoginSecuritySettings(null, true, true, 1, null, null, null));
        testRealm.declareSuspensionAttributes();
        enablePasswordGrant();
        orgService.create(testRealm.name(),
                new CreateOrgRequest(ORG, Set.of(), "olivia@acme.test", PASSWORD, "Olivia", "Owner"));
        ownerId = userId("olivia@acme.test");
        paulId = member("paul");
    }

    @AfterEach
    void cleanUp() {
        try {
            for (String org : List.of(ORG, "globex")) {
                try {
                    orgService.delete(testRealm.name(), org);
                } catch (OrgNotFoundException ignored) {
                    // not created by this test
                }
            }
            testRealm.resource().users().list(0, 1000)
                    .forEach(user -> testRealm.resource().users().get(user.getId()).remove());
        } catch (RuntimeException e) {
            log.warn("Cleanup failed, recreating the test realm", e);
            testRealm.close();
            testRealm = TestRealm.create();
        }
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    // ---- REST: security and status codes

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void aMemberLockedByAWrongPasswordIsReportedThenUnlocked() throws Exception {
        assertEquals(400, logIn("paul", "wrong-password").statusCode());

        lockoutOf(paulId).then().statusCode(200)
                .body("locked", org.hamcrest.Matchers.equalTo(true))
                .body("lastFailure", org.hamcrest.Matchers.notNullValue());
        assertEquals(400, logIn("paul", PASSWORD).statusCode(), "still locked: even the right password is refused");

        unlockOf(paulId).then().statusCode(204);

        lockoutOf(paulId).then().statusCode(200).body("locked", org.hamcrest.Matchers.equalTo(false));
        assertEquals(200, logIn("paul", PASSWORD).statusCode(), "unlocked: the right password works again");
    }

    // "Forgot password?" works while the member is locked, and completing the reset clears the login failures:
    // driven for real through the login page's own flow (login-actions/reset-credentials), since the admin
    // execute-actions-email InvitationMailerTest uses for its own purposes does not clear the lockout (measured:
    // the reset must go through the login flow itself, not an admin-triggered action email).
    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void forgotPasswordClearsTheLockout() throws Exception {
        configureSmtp();
        // Mailpit is shared by all test runs: a unique address per run isolates this test's email from any
        // leftover email a previous run sent to paul (same pattern as InvitationMailerTest)
        String email = "paul-" + UUID.randomUUID().toString().substring(0, 8) + "@acme.test";
        UserRepresentation paul = user(paulId);
        paul.setEmail(email);
        testRealm.resource().users().get(paulId).update(paul);
        assertEquals(400, logIn("paul", "wrong-password").statusCode());
        lockoutOf(paulId).then().statusCode(200).body("locked", org.hamcrest.Matchers.equalTo(true));

        Map<String, String> flowCookies = triggerForgotPassword(email);
        await().atMost(Duration.ofSeconds(10)).until(() -> emailsTo(email) == 1);
        followResetLink(resetLinkFor(email), flowCookies, "new-password");

        lockoutOf(paulId).then().statusCode(200).body("locked", org.hamcrest.Matchers.equalTo(false));
        assertEquals(200, logIn("paul", "new-password").statusCode(), "the reset cleared the lockout and set the new password");
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void unlockingAMemberWhoIsNotLockedIsIdempotent() {
        unlockOf(paulId).then().statusCode(204);
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void aMemberWithNoFailureHasNoLastFailure() {
        lockoutOf(paulId).then().statusCode(200)
                .body("locked", org.hamcrest.Matchers.equalTo(false))
                .body("lastFailure", org.hamcrest.Matchers.nullValue());
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void unlockingADisabledMemberLeavesItDisabled() throws Exception {
        assertEquals(400, logIn("paul", "wrong-password").statusCode());
        lockoutOf(paulId).then().statusCode(200).body("locked", org.hamcrest.Matchers.equalTo(true));
        memberService.setEnabled(testRealm.name(), ORG, paulId, false, "alice-id");

        unlockOf(paulId).then().statusCode(204);

        assertFalse(user(paulId).isEnabled());
        assertEquals(400, logIn("paul", PASSWORD).statusCode(), "still disabled, not locked: cannot log in either way");
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void unlockingASuspendedMemberLeavesItSuspended() throws Exception {
        assertEquals(400, logIn("paul", "wrong-password").statusCode());
        lockoutOf(paulId).then().statusCode(200).body("locked", org.hamcrest.Matchers.equalTo(true));
        suspensionService.suspendMember(testRealm.name(), ORG, paulId, "policy breach", "owner-id");

        unlockOf(paulId).then().statusCode(204);

        assertFalse(user(paulId).isEnabled());
        assertTrue(SuspensionAttributes.of(user(paulId)).isPresent());
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void unlockingTheOwnerIsAllowed() throws Exception {
        assertEquals(400, logIn("olivia@acme.test", "wrong-password").statusCode());
        lockoutOf(ownerId).then().statusCode(200).body("locked", org.hamcrest.Matchers.equalTo(true));

        unlockOf(ownerId).then().statusCode(204);

        lockoutOf(ownerId).then().statusCode(200).body("locked", org.hamcrest.Matchers.equalTo(false));
    }

    // No self-check on these endpoints, unlike setEnabled: the caller unlocking itself is allowed. There is in fact
    // no "self" to special-case here, since OrgAdminResource.lockout / unlock never read the caller's identity
    // (unlike setEnabled, which takes the JWT subject): a plain service-level call, not a security test.
    @Test
    void aMemberCanUnlockItself() throws Exception {
        assertEquals(400, logIn("paul", "wrong-password").statusCode());

        memberService.unlock(testRealm.name(), ORG, paulId);

        assertFalse(memberService.lockout(testRealm.name(), ORG, paulId).locked());
    }

    @Test
    @TestSecurity(user = "carol", roles = "org-acme:org-user")
    void simpleOrgUserGets403OnBothVerbs() {
        lockoutOf(paulId).then().statusCode(403);
        unlockOf(paulId).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "mallory", roles = "org-globex:org-admin")
    void adminOfAnotherOrgGets403() {
        lockoutOf(paulId).then().statusCode(403);
        unlockOf(paulId).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void realmOwnerCanReadAndClearTheLockoutOfAnyOrg() throws Exception {
        assertEquals(400, logIn("paul", "wrong-password").statusCode());

        lockoutOf(paulId).then().statusCode(200).body("locked", org.hamcrest.Matchers.equalTo(true));
        unlockOf(paulId).then().statusCode(204);
    }

    @Test
    void anonymousGets401() {
        given().when().get(URL, ORG, paulId).then().statusCode(401);
        given().when().delete(URL, ORG, paulId).then().statusCode(401);
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-nope:org-admin")
    void unknownOrgGets404() {
        given().when().get(URL, "nope", paulId).then().statusCode(404);
        given().when().delete(URL, "nope", paulId).then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void aUserOfAnotherOrgOrUnknownGets404() {
        orgService.create(testRealm.name(),
                new CreateOrgRequest("globex", Set.of(), "gina@globex.test", null, "Gina", "Test"));
        String ginaId = userId("gina@globex.test");

        lockoutOf(ginaId).then().statusCode(404);
        lockoutOf("00000000-0000-0000-0000-000000000000").then().statusCode(404);
        // DELETE goes through a different code path (it re-checks under the locks): covered separately
        unlockOf(ginaId).then().statusCode(404);
        unlockOf("00000000-0000-0000-0000-000000000000").then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void aServiceAccountUserGets404() {
        serviceAccountService.create(testRealm.name(), ORG, new CreateServiceAccountRequest("batch", null, null));
        String saClientId = OrgClients.serviceAccountClientId(ORG, "batch");
        String saUserId = testRealm.resource().clients().findByClientId(saClientId).stream()
                .findFirst()
                .map(c -> testRealm.resource().clients().get(c.getId()).getServiceAccountUser().getId())
                .orElseThrow();

        lockoutOf(saUserId).then().statusCode(404);
        unlockOf(saUserId).then().statusCode(404);
    }

    // ---- locks

    @Test
    void unlockIsRefusedWhileTheMemberIsBeingRemoved() throws Exception {
        assertEquals(400, logIn("paul", "wrong-password").statusCode());
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Mockito.doAnswer(invocation -> {
                    inside.countDown();
                    release.await();
                    return invocation.callRealMethod();
                })
                .doCallRealMethod()
                .when(orgs).removeMember(anyString(), anyString(), anyString());

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> remove = executor.submit(() -> memberService.remove(testRealm.name(), ORG, paulId));
            assertTrue(inside.await(30, TimeUnit.SECONDS));

            assertThrowsExactly(ResourceBusyException.class,
                    () -> memberService.unlock(testRealm.name(), ORG, paulId));

            release.countDown();
            remove.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    // ---- helpers

    private io.restassured.response.Response lockoutOf(String userId) {
        return given().when().get(URL, ORG, userId);
    }

    private io.restassured.response.Response unlockOf(String userId) {
        return given().when().delete(URL, ORG, userId);
    }

    private String userId(String email) {
        return testRealm.resource().users().searchByEmail(email, true).getFirst().getId();
    }

    private UserRepresentation user(String userId) {
        return testRealm.resource().users().get(userId).toRepresentation();
    }

    /** The login client of the realm (clientId = realm name) accepts the password grant for the test. */
    private void enablePasswordGrant() {
        var clients = testRealm.resource().clients();
        String uuid = clients.findByClientId(testRealm.name()).get(0).getId();
        ClientRepresentation client = clients.get(uuid).toRepresentation();
        client.setDirectAccessGrantsEnabled(true);
        clients.get(uuid).update(client);
    }

    /** A member who can log in by password grant right away: created with a password, then reused by the org. */
    private String member(String username) {
        UserRepresentation user = new UserRepresentation();
        user.setUsername(username);
        user.setEmail(username + "@acme.test");
        user.setEmailVerified(true);
        user.setFirstName(username);
        user.setLastName("Test");
        user.setEnabled(true);
        CredentialRepresentation credential = new CredentialRepresentation();
        credential.setType(CredentialRepresentation.PASSWORD);
        credential.setValue(PASSWORD);
        credential.setTemporary(false);
        user.setCredentials(List.of(credential));
        testRealm.createUser(user);
        return memberService.add(testRealm.name(), ORG, new AddMemberRequest(user.getEmail(), username, "Test")).id();
    }

    private HttpResponse<String> logIn(String username, String password) throws Exception {
        String body = Map.of("grant_type", "password", "client_id", testRealm.name(),
                        "username", username, "password", password).entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        keycloakUrl + "/realms/" + testRealm.name() + "/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private void configureSmtp() {
        realmProvisioner.configureSmtp(testRealm.name(),
                new SmtpSettings("mailpit", 1025, "no-reply@orgkeep.test", null, null, null, false, false));
    }

    private static final String REDIRECT_URI = "https://example.test/callback";

    /** The login page's own links are server-relative (no host): resolved against Keycloak, not the app under test. */
    private String absolute(String maybeRelativeUrl) {
        return maybeRelativeUrl.startsWith("http") ? maybeRelativeUrl : keycloakUrl + maybeRelativeUrl;
    }

    /** The login client accepts a real authorization request, needed to reach its "Forgot password?" link. */
    private void allowRedirectUri() {
        var clients = testRealm.resource().clients();
        String uuid = clients.findByClientId(testRealm.name()).get(0).getId();
        ClientRepresentation client = clients.get(uuid).toRepresentation();
        client.setRedirectUris(List.of(REDIRECT_URI));
        clients.get(uuid).update(client);
    }

    /**
     * Drives the login page's own "Forgot password?" flow for real, the way a browser would: starts a real
     * authorization request (needed for the reset to complete a full login and clear the lockout, unlike visiting
     * the reset credentials page directly), follows its "Forgot password?" link, then submits the member's email.
     *
     * @return the session cookies of this flow, to carry into {@link #followResetLink}: the link mailed by this
     *         flow is tied to the restart cookie set here, unlike an invitation's action token link
     */
    private Map<String, String> triggerForgotPassword(String email) throws Exception {
        allowRedirectUri();
        // the login client requires PKCE (RealmMapper.toLoginClient): a fixed verifier is enough, the flow is
        // never completed up to the token endpoint
        String codeVerifier = "a-fixed-code-verifier-long-enough-for-pkce-S256";
        String codeChallenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(codeVerifier.getBytes(StandardCharsets.UTF_8)));
        Response loginPage = given()
                .queryParam("client_id", testRealm.name())
                .queryParam("response_type", "code")
                .queryParam("redirect_uri", REDIRECT_URI)
                .queryParam("scope", "openid")
                .queryParam("code_challenge", codeChallenge)
                .queryParam("code_challenge_method", "S256")
                .get(keycloakUrl + "/realms/" + testRealm.name() + "/protocol/openid-connect/auth");
        loginPage.then().statusCode(200);
        Map<String, String> cookies = new HashMap<>(loginPage.getCookies());

        // identity-first (the realm's default): the username step comes first, "Forgot password?" only shows once
        // the password step is reached
        String usernameFormAction = formAction(loginPage.asString(), "kc-form-login");
        Response passwordStep = given().cookies(cookies).formParam("username", email).post(usernameFormAction);
        passwordStep.then().statusCode(200);
        cookies.putAll(passwordStep.getCookies());

        Matcher forgotPasswordLink = Pattern.compile("href=\"([^\"]*login-actions/reset-credentials[^\"]*)\"")
                .matcher(passwordStep.asString());
        if (!forgotPasswordLink.find()) {
            throw new IllegalStateException("No 'Forgot password?' link on the password step: " + passwordStep.asString());
        }

        Response resetPage = given().cookies(cookies).get(absolute(forgotPasswordLink.group(1).replace("&amp;", "&")));
        resetPage.then().statusCode(200);
        cookies.putAll(resetPage.getCookies());
        String formAction = formAction(resetPage.asString(), "kc-reset-password-form");

        Response submitted = given().cookies(cookies)
                .formParam("username", email)
                .post(formAction);
        submitted.then().statusCode(200);
        cookies.putAll(submitted.getCookies());
        return cookies;
    }

    /** Reads the reset link Keycloak put in the latest email sent to that address, through the Mailpit API. */
    private String resetLinkFor(String address) {
        String messageId = given()
                .queryParam("query", "to:" + address)
                .get(MAILPIT_API + "/search")
                .then().statusCode(200)
                .extract().path("messages[0].ID");
        String html = given()
                .get(MAILPIT_API + "/message/" + messageId)
                .then().statusCode(200)
                .extract().path("HTML");
        Matcher link = Pattern.compile("href=\"([^\"]*login-actions/[^\"]*)\"").matcher(html);
        if (!link.find()) {
            throw new IllegalStateException("No reset link found in the email to " + address);
        }
        return link.group(1).replace("&amp;", "&");
    }

    /**
     * Follows the reset link like a browser would (same pattern as InvitationMailerTest.followInvitationLink),
     * carrying the cookies of the flow that requested it: unlike an invitation's action token, this link is tied
     * to the restart cookie set by {@link #triggerForgotPassword}.
     */
    private void followResetLink(String link, Map<String, String> flowCookies, String newPassword) {
        Response response = given().cookies(flowCookies).get(link);
        response.then().statusCode(200);
        Map<String, String> cookies = new HashMap<>(flowCookies);
        cookies.putAll(response.getCookies());
        String page = response.asString();

        // Keycloak shows a "click here to proceed" confirmation first (against email scanners prefetching the
        // link): the session cookie set by that GET makes the very same link start the required action for real
        Matcher proceed = Pattern.compile("href=\"([^\"]*login-actions/action-token[^\"]*)\"").matcher(page);
        if (proceed.find()) {
            response = given().cookies(cookies).get(proceed.group(1).replace("&amp;", "&"));
            response.then().statusCode(200);
            cookies.putAll(response.getCookies());
            page = response.asString();
        }

        String formAction = formAction(page, "kc-passwd-update-form");
        Response result = given().cookies(cookies)
                .formParam("password-new", newPassword)
                .formParam("password-confirm", newPassword)
                .post(formAction);
        // this reset carries a full authorization request (triggerForgotPassword): completing it finishes the
        // login too, so Keycloak redirects to the client instead of showing its own "account updated" page
        if (result.statusCode() == 200 && result.asString().contains("kc-passwd-update-form")) {
            throw new IllegalStateException("The password was rejected: " + result.asString());
        }
        result.then().statusCode(org.hamcrest.Matchers.isIn(List.of(200, 302)));
    }

    /** The action URL of the named form, whatever the order of its attributes (the realm's theme may differ). */
    private String formAction(String html, String formId) {
        Matcher tags = Pattern.compile("<form\\b[^>]*>").matcher(html);
        while (tags.find()) {
            String tag = tags.group();
            if (tag.contains("id=\"" + formId + "\"")) {
                Matcher action = Pattern.compile("action=\"([^\"]*)\"").matcher(tag);
                if (action.find()) {
                    return action.group(1).replace("&amp;", "&");
                }
            }
        }
        throw new IllegalStateException("No form '" + formId + "' found in the page: " + html);
    }

    private int emailsTo(String address) {
        return given()
                .queryParam("query", "to:" + address)
                .get(MAILPIT_API + "/search")
                .then().statusCode(200)
                .extract().path("messages_count");
    }
}
