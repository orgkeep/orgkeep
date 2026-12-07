package org.orgkeep.components.organisation.twofactor;

import com.fasterxml.jackson.databind.JsonNode;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.representations.idm.UserRepresentation;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.ServiceAccountService;
import org.orgkeep.api.TwoFactorService;
import org.orgkeep.api.UserGroupService;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateServiceAccountRequest;
import org.orgkeep.api.model.CreateUserGroupRequest;
import org.orgkeep.api.model.ServiceAccountCreated;
import org.orgkeep.components.realm.twofactor.TwoFactorRealmSetup;
import org.orgkeep.fixtures.BrowserLogin;
import org.orgkeep.fixtures.BrowserLogin.Outcome;
import org.orgkeep.fixtures.TestRealm;

import java.net.http.HttpResponse;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real browser-flow logins against Keycloak (login client, code + PKCE, Keycloak's own pages posted with a cookie
 * jar): what the second factor policy of an organisation does to its members, to the members of other
 * organisations and to the realm owner. One realm for the class, one organisation per test.
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TwoFactorLoginTest {
    @Inject RealmProvisioner realmProvisioner;
    @Inject TwoFactorRealmSetup setup;
    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject UserGroupService userGroupService;
    @Inject ServiceAccountService serviceAccountService;
    @Inject TwoFactorService twoFactorService;

    private TestRealm testRealm;
    private String realm;
    private BrowserLogin browser;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
        realm = testRealm.name();
        realmProvisioner.ensureDefaults(realm);
        setup.setup(realm);
        browser = new BrowserLogin(testRealm, realm);
        browser.allowRedirects();
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    @Test
    void policyOnSendsEveryMemberWithoutOtpToEnrolmentAndMembersAddedLater() throws Exception {
        orgService.create(realm, new CreateOrgRequest("on-org", Set.of(), email("owner", "on-org"), null, "Bob", "Owner"));
        // the owner is the user created with the org (invited, no password): give him one
        setPassword("owner@on-org.test");
        memberAndTeam("on-org", "claire", null);
        memberAndTeam("on-org", "dave", "sales");
        twoFactorService.setRequired(realm, "on-org", true, "caller", false);

        assertEquals("ENROLLED", browser.login("owner@on-org.test").stage());
        assertEquals("ENROLLED", browser.login("claire@on-org.test").stage());
        assertEquals("ENROLLED", browser.login("dave@on-org.test").stage());
        // enrolled: challenged once, not enrolled again
        assertEquals("CHALLENGED", browser.login("claire@on-org.test").stage());
        // a member added afterwards needs nothing from the org admin
        memberAndTeam("on-org", "erin", null);
        assertEquals("ENROLLED", browser.login("erin@on-org.test").stage());
    }

    @Test
    void otherOrganisationsAndTheRealmOwnerAreNotAskedForASecondFactor() throws Exception {
        orgService.create(realm, new CreateOrgRequest("forced-org", Set.of(), null, null));
        orgService.create(realm, new CreateOrgRequest("free-org", Set.of(), null, null));
        memberAndTeam("forced-org", "forced", null);
        memberAndTeam("free-org", "gina", null);
        twoFactorService.setRequired(realm, "forced-org", true, null, false);
        String ownerId = testRealm.createUser(BrowserLogin.user("owner@realm.test"));
        testRealm.createRealmRole("realm-owner");
        testRealm.grantRealmRole(ownerId, "realm-owner");

        assertEquals("NONE", browser.login("gina@free-org.test").stage());
        assertEquals("NONE", browser.login("owner@realm.test").stage());
        assertEquals("ENROLLED", browser.login("forced@forced-org.test").stage());
    }

    @Test
    void aVoluntaryOtpIsStillChallengedOnceInAnOrganisationWithoutPolicy() throws Exception {
        orgService.create(realm, new CreateOrgRequest("vol-org", Set.of(), null, null));
        UserRepresentation hugo = BrowserLogin.user("hugo@vol-org.test");
        hugo.setRequiredActions(java.util.List.of("CONFIGURE_TOTP"));
        testRealm.createUser(hugo);
        memberService.add(realm, "vol-org", new AddMemberRequest("hugo@vol-org.test", "hugo", "Test"));

        assertEquals("ENROLLED", browser.login("hugo@vol-org.test").stage());
        assertEquals("CHALLENGED", browser.login("hugo@vol-org.test").stage());
    }

    @Test
    void otpEnforcedAloneForcesEnrolment() throws Exception {
        orgService.create(realm, new CreateOrgRequest("enf-org", Set.of(), null, null));
        memberAndTeam("enf-org", "frank", null);
        var policy = twoFactorService.setEnforced(realm, "enf-org", true, null);
        // only otp-enforced is mapped: the composite is what makes the flow's condition see otp-required
        assertTrue(policy.enforced());

        assertEquals("ENROLLED", browser.login("frank@enf-org.test").stage());
        assertEquals("CHALLENGED", browser.login("frank@enf-org.test").stage());
    }

    @Test
    void policyOffForcesNobodyButAnEnrolledMemberIsStillChallenged() throws Exception {
        orgService.create(realm, new CreateOrgRequest("off-org", Set.of(), null, null));
        memberAndTeam("off-org", "ivy", null);
        twoFactorService.setRequired(realm, "off-org", true, null, false);
        assertEquals("ENROLLED", browser.login("ivy@off-org.test").stage());

        twoFactorService.setRequired(realm, "off-org", false, null, false);
        memberAndTeam("off-org", "jack", null);

        assertEquals("NONE", browser.login("jack@off-org.test").stage());
        assertEquals("CHALLENGED", browser.login("ivy@off-org.test").stage());
    }

    @Test
    void turningThePolicyOnEndsTheSessions() throws Exception {
        orgService.create(realm, new CreateOrgRequest("sess-org", Set.of(), null, null));
        memberAndTeam("sess-org", "kim", null);
        Outcome outcome = browser.login("kim@sess-org.test");
        assertEquals("NONE", outcome.stage());
        String refreshToken = browser.tokens(outcome).path("refresh_token").asText();
        assertEquals(200, browser.refreshStatus(refreshToken));

        twoFactorService.setRequired(realm, "sess-org", true, null, false);

        assertEquals(400, browser.refreshStatus(refreshToken));
    }

    @Test
    void serviceAccountsAreUnaffectedAndTheRolesStayOutOfTokens() throws Exception {
        orgService.create(realm, new CreateOrgRequest("tok-org", Set.of(), null, null));
        memberAndTeam("tok-org", "lena", null);
        ServiceAccountCreated sa = serviceAccountService.create(realm, "tok-org", new CreateServiceAccountRequest("billing", null, null));
        twoFactorService.setEnforced(realm, "tok-org", true, null);

        HttpResponse<String> grant = browser.clientCredentials(sa.credentials().clientId(), sa.credentials().clientSecret());
        assertEquals(200, grant.statusCode());
        assertFalse(grant.body().contains("otp-"), "the roles must not reach a service account's token");

        Outcome outcome = browser.login("lena@tok-org.test");
        assertEquals("ENROLLED", outcome.stage());
        JsonNode tokens = browser.tokens(outcome);
        assertFalse(tokens.path("access_token").asText().contains("otp-"));
        assertFalse(BrowserLogin.claims(tokens.path("access_token").asText()).toString().contains("otp-"));
        assertFalse(BrowserLogin.claims(tokens.path("id_token").asText()).toString().contains("otp-"));
    }

    // ---- helpers

    private static String email(String username, String org) {
        return username + "@" + org + ".test";
    }

    /** A user with a password who joins the org (and the team, when given). */
    private void memberAndTeam(String org, String username, String team) {
        UserRepresentation user = BrowserLogin.user(email(username, org));
        testRealm.createUser(user);
        String id = memberService.add(realm, org, new AddMemberRequest(user.getEmail(), username, "Test")).id();
        if (team != null) {
            try {
                userGroupService.create(realm, org, new CreateUserGroupRequest(team));
            } catch (RuntimeException alreadyThere) {
                // created by an earlier member
            }
            userGroupService.addMember(realm, org, team, id);
        }
    }

    private void setPassword(String username) {
        var users = testRealm.resource().users();
        String id = users.search(username, true).get(0).getId();
        var credential = new org.keycloak.representations.idm.CredentialRepresentation();
        credential.setType("password");
        credential.setValue(BrowserLogin.PASSWORD);
        credential.setTemporary(false);
        users.get(id).resetPassword(credential);
        // Keycloak's UserCreated invitation left an UPDATE_PASSWORD action on a user created by Orgkeep
        UserRepresentation user = users.get(id).toRepresentation();
        user.setRequiredActions(java.util.List.of());
        user.setEmailVerified(true);
        users.get(id).update(user);
    }
}
