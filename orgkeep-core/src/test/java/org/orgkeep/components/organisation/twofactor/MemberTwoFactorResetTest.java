package org.orgkeep.components.organisation.twofactor;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.Mockito;
import org.orgkeep.api.AccountSuspensionService;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.ServiceAccountService;
import org.orgkeep.api.TotpEnrolmentService;
import org.orgkeep.api.TwoFactorService;
import org.orgkeep.api.exceptions.OperationNotAllowedException;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.ConfirmTotpRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateServiceAccountRequest;
import org.orgkeep.api.model.TotpEnrolment;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockMode;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.ResourceLocks;
import org.orgkeep.components.realm.twofactor.TwoFactorRealmSetup;
import org.orgkeep.fixtures.BrowserLogin;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.web.CurrentRealm;

import java.util.List;
import java.util.Set;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reset of a member's second factor: DELETE /organisations/{org}/members/{userId}/two-factor. The REST calls check
 * who may call it and the status codes; the real logins show the effect (sessions ended, enrolment asked again).
 * Authenticators are set up through the enrolment service, as the realm owner's backend does. One realm for the
 * class, members named after the test that needs them.
 * <p>
 * The roles in @TestSecurity use the form produced by OrgRolesAugmentor: "org-{org}:{role}"; @OidcSecurity gives the
 * principal the "sub" claim the resource reads as the caller.
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MemberTwoFactorResetTest {
    private static final String ORG = "reset-acme";
    private static final String OTHER_ORG = "reset-globex";
    private static final String URL = "/api/organisations/{org}/members/{userId}/two-factor";

    @Inject RealmProvisioner realmProvisioner;
    @Inject TwoFactorRealmSetup setup;
    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject ServiceAccountService serviceAccountService;
    @Inject AccountSuspensionService suspensionService;
    @Inject TwoFactorService twoFactorService;
    @Inject TotpEnrolmentService enrolmentService;
    @Inject ResourceLocks locks;
    @InjectMock CurrentRealm currentRealm;

    private TestRealm testRealm;
    private String realm;
    private BrowserLogin browser;
    private String ownerId;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
        realm = testRealm.name();
        realmProvisioner.ensureDefaults(realm);
        setup.setup(realm);
        testRealm.declareSuspensionAttributes();
        browser = new BrowserLogin(testRealm, realm);
        browser.allowRedirects();
        ownerId = orgService.create(realm, new CreateOrgRequest(ORG, Set.of(), "olivia@" + ORG + ".test", null,
                "Olivia", "Owner")).ownerId();
        orgService.create(realm, new CreateOrgRequest(OTHER_ORG, Set.of(), null, null));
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
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    @OidcSecurity(claims = @Claim(key = "sub", value = "alice-id"))
    void resetRemovesTheAuthenticatorEndsTheSessionsAndIsIdempotent() throws Exception {
        String claire = memberWithAuthenticator(ORG, "claire");
        var outcome = browser.login(email("claire", ORG));
        assertEquals("CHALLENGED", outcome.stage());
        String refreshToken = browser.tokens(outcome).path("refresh_token").asText();
        assertEquals(200, browser.refreshStatus(refreshToken));

        reset(ORG, claire).then().statusCode(204);

        assertFalse(hasAuthenticator(claire));
        assertEquals(400, browser.refreshStatus(refreshToken));
        // nothing left to remove: only the logout happens
        reset(ORG, claire).then().statusCode(204);
        assertEquals("NONE", browser.login(email("claire", ORG)).stage());
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    @OidcSecurity(claims = @Claim(key = "sub", value = "alice-id"))
    void withThePolicyOnTheNextLoginAsksForTheEnrolmentAgain() throws Exception {
        orgService.create(realm, new CreateOrgRequest("reset-forced", Set.of(), null, null));
        String dave = memberWithAuthenticator("reset-forced", "dave");
        twoFactorService.setRequired(realm, "reset-forced", true, null, false);
        assertEquals("CHALLENGED", browser.login(email("dave", "reset-forced")).stage());

        given().when().delete(URL, "reset-forced", dave).then().statusCode(403);
        twoFactorService.reset(realm, "reset-forced", dave, "alice-id", false);

        assertEquals("ENROLLED", browser.login(email("dave", "reset-forced")).stage());
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    @OidcSecurity(claims = @Claim(key = "sub", value = "alice-id"))
    void anOrgAdminCannotResetAnOwner() {
        memberWithAuthenticatorFor(ownerId, "olivia@" + ORG + ".test");

        reset(ORG, ownerId).then().statusCode(409);

        assertTrue(hasAuthenticator(ownerId));
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    @OidcSecurity(claims = @Claim(key = "sub", value = "boss-id"))
    void theRealmOwnerCanResetAnOwner() {
        String id = memberWithAuthenticatorFor(ownerId, "olivia@" + ORG + ".test");

        reset(ORG, id).then().statusCode(204);

        assertFalse(hasAuthenticator(id));
        // an unknown organisation is 404 for the realm owner (an org admin gets 403 on any org that is not theirs)
        reset("no-such-org", id).then().statusCode(404);
    }

    @Test
    void nobodyCanResetTheirOwn() {
        String erin = member(ORG, "erin");

        assertThrows(OperationNotAllowedException.class, () -> twoFactorService.reset(realm, ORG, erin, erin, false));
        // the realm owner too, whether or not the member is an owner
        assertThrows(OperationNotAllowedException.class, () -> twoFactorService.reset(realm, ORG, erin, erin, true));
    }

    @Test
    @TestSecurity(user = "mallory", roles = "org-" + OTHER_ORG + ":org-admin")
    @OidcSecurity(claims = @Claim(key = "sub", value = "mallory-id"))
    void anAdminOfAnotherOrganisationGets403() {
        String frank = member(ORG, "frank");

        reset(ORG, frank).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "bob", roles = "org-" + ORG + ":org-user")
    @OidcSecurity(claims = @Claim(key = "sub", value = "bob-id"))
    void aPlainMemberGets403() {
        reset(ORG, member(ORG, "gina")).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    @OidcSecurity(claims = @Claim(key = "sub", value = "alice-id"))
    void aUserOfAnotherOrganisationAServiceAccountAndUnknownIdsAreNotFound() {
        String stranger = member(OTHER_ORG, "stranger");
        String serviceAccount = serviceAccountService
                .create(realm, ORG, new CreateServiceAccountRequest("batch", null, null)).serviceAccount().userId();

        reset(ORG, stranger).then().statusCode(404);
        reset(ORG, serviceAccount).then().statusCode(404);
        reset(ORG, "00000000-0000-0000-0000-000000000000").then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    @OidcSecurity(claims = @Claim(key = "email", value = "alice@acme.test"))
    void aTokenWithoutSubjectGets401() {
        reset(ORG, member(ORG, "hugo")).then().statusCode(401);
    }

    @Test
    void anonymousGets401() {
        given().when().delete(URL, ORG, ownerId).then().statusCode(401);
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    @OidcSecurity(claims = @Claim(key = "sub", value = "alice-id"))
    void aDisabledMemberAndASuspendedMemberCanBeResetAndStayAsTheyWere() {
        String ivy = memberWithAuthenticator(ORG, "ivy");
        memberService.setEnabled(realm, ORG, ivy, false, "alice-id");
        String jack = memberWithAuthenticator(ORG, "jack");
        suspensionService.suspendMember(realm, ORG, jack, "unpaid", "boss-id");
        UserRepresentation suspendedBefore = user(jack);

        reset(ORG, ivy).then().statusCode(204);
        reset(ORG, jack).then().statusCode(204);

        assertFalse(hasAuthenticator(ivy));
        assertFalse(hasAuthenticator(jack));
        assertFalse(user(ivy).isEnabled());
        UserRepresentation suspendedAfter = user(jack);
        assertFalse(suspendedAfter.isEnabled());
        assertEquals(suspendedBefore.getAttributes(), suspendedAfter.getAttributes());
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    @OidcSecurity(claims = @Claim(key = "sub", value = "alice-id"))
    void aChangeInProgressOnTheMemberGets409() {
        String kim = memberWithAuthenticator(ORG, "kim");

        try (HeldLocks ignored = locks.acquire(LockRequest.userById(realm, kim, LockMode.EXCLUSIVE))) {
            // another thread: the lock is not re-entrant for another caller, the wait is short
            Response response = java.util.concurrent.CompletableFuture
                    .supplyAsync(() -> reset(ORG, kim)).join();
            response.then().statusCode(409);
        }
        assertTrue(hasAuthenticator(kim));
    }

    // ---- helpers

    private static String email(String username, String org) {
        return username + "@" + org + ".test";
    }

    private Response reset(String org, String userId) {
        return given().when().delete(URL, org, userId);
    }

    private String member(String org, String username) {
        UserRepresentation user = BrowserLogin.user(email(username, org));
        testRealm.createUser(user);
        return memberService.add(realm, org, new AddMemberRequest(user.getEmail(), username, "Test")).id();
    }

    private String memberWithAuthenticator(String org, String username) {
        return memberWithAuthenticatorFor(member(org, username), email(username, org));
    }

    /** Enrols an authenticator as the realm owner's backend does (start, then confirm with a code), @return the id. */
    private String memberWithAuthenticatorFor(String userId, String loginName) {
        if (hasAuthenticator(userId)) {
            return userId;
        }
        TotpEnrolment enrolment = enrolmentService.start(realm, userId);
        String code = Totp.code(enrolment.secret(), "HmacSHA1", enrolment.digits(),
                System.currentTimeMillis() / 1000 / enrolment.period());
        enrolmentService.confirm(realm, userId, new ConfirmTotpRequest(enrolment.secret(), code, null), "backend");
        browser.knowSecret(loginName, enrolment.secret());
        return userId;
    }

    private boolean hasAuthenticator(String userId) {
        List<CredentialRepresentation> credentials = testRealm.resource().users().get(userId).credentials();
        return credentials.stream().anyMatch(credential -> "otp".equals(credential.getType()));
    }

    private UserRepresentation user(String userId) {
        return testRealm.resource().users().get(userId).toRepresentation();
    }
}
