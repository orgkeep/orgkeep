package org.orgkeep.components.organisation.twofactor;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.mockito.InjectSpy;
import io.quarkus.test.security.TestSecurity;
import io.restassured.http.ContentType;
import io.vertx.core.eventbus.EventBus;
import io.vertx.core.eventbus.MessageConsumer;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.Mockito;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.TwoFactorService;
import org.orgkeep.api.events.TwoFactorAllOrganisationsChanged;
import org.orgkeep.api.events.TwoFactorPolicyChanged;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.TwoFactor;
import org.orgkeep.api.model.TwoFactorAllOrganisationsRequest;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockMode;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.ResourceLocks;
import org.orgkeep.components.realm.twofactor.TwoFactorRealmSetup;
import org.orgkeep.fixtures.BrowserLogin;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import org.orgkeep.web.CurrentRealm;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The realm owner's "all organisations" setting: GET / PUT /admin/two-factor. Turning it on maps otp-enforced on
 * every organisation, present and future, and ends their members' sessions; turning it off lifts every otp-enforced
 * mapping and leaves the org admins' otp-required.
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TwoFactorAllOrganisationsTest {
    private static final String A = "it-all-a";
    private static final String B = "it-all-b";
    private static final String C = "it-all-c";
    private static final String PATH = "/api/admin/two-factor";

    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject TwoFactorService twoFactorService;
    @Inject TwoFactorRealmSetup setup;
    @Inject RealmProvisioner realmProvisioner;
    @Inject ResourceLocks locks;
    @Inject EventBus eventBus;
    @InjectMock CurrentRealm currentRealm;
    @InjectSpy KeycloakOrgs orgs;

    private TestRealm testRealm;
    private String realm;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
        realm = testRealm.name();
        realmProvisioner.ensureDefaults(realm);
        setup.setup(realm);
    }

    @BeforeEach
    void stubCurrentRealm() {
        Mockito.when(currentRealm.name()).thenReturn(realm);
    }

    @AfterEach
    void cleanUp() {
        Mockito.reset(orgs);
        twoFactorService.setAllOrganisations(realm, false, null);
        for (String org : Set.of(A, B, C)) {
            try {
                orgService.delete(realm, org);
            } catch (OrgNotFoundException ignored) {
                // not created by this test
            }
        }
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void turningOnImposesOnEveryOrgEndsSessionsPublishesAndCoversNewOrgs() throws Exception {
        create(A);
        create(B);
        String memberA = member(A, "ann");
        String memberB = member(B, "ben");
        String ownerId = testRealm.createUser(BrowserLogin.user("owner@realm.test"));
        testRealm.createRealmRole("realm-owner");
        testRealm.grantRealmRole(ownerId, "realm-owner");
        BrowserLogin browser = new BrowserLogin(testRealm, realm);
        browser.allowRedirects();
        assertEquals("NONE", browser.login("ann@" + A + ".test").stage());
        assertEquals("NONE", browser.login("ben@" + B + ".test").stage());
        assertEquals(1, sessions(memberA));
        assertEquals(1, sessions(memberB));

        List<Object> events = new CopyOnWriteArrayList<>();
        MessageConsumer<TwoFactorPolicyChanged> policies = eventBus.consumer(TwoFactorPolicyChanged.ADDRESS, m -> events.add(m.body()));
        MessageConsumer<TwoFactorAllOrganisationsChanged> all = eventBus.consumer(TwoFactorAllOrganisationsChanged.ADDRESS, m -> events.add(m.body()));
        try {
            put(true).then().statusCode(200).body("allOrganisations", equalTo(true));
            given().when().get(PATH).then().statusCode(200).body("allOrganisations", equalTo(true));
            Thread.sleep(500);
        } finally {
            policies.unregister();
            all.unregister();
        }

        assertEquals(Set.of(TwoFactor.ENFORCED_ROLE), roles(A));
        assertEquals(Set.of(TwoFactor.ENFORCED_ROLE), roles(B));
        assertEquals(0, sessions(memberA));
        assertEquals(0, sessions(memberB));
        assertEquals("true", testRealm.resource().toRepresentation().getAttributes().get(TwoFactor.ALL_ORGS_ATTRIBUTE));
        assertEquals(2, events.stream().filter(e -> e instanceof TwoFactorPolicyChanged p
                && p.enforced() && "REALM_OWNER".equals(p.source())).count());
        assertTrue(events.contains(new TwoFactorAllOrganisationsChanged(realm, true, null)));

        // an org created afterwards gets it at creation
        create(C);
        assertEquals(Set.of(TwoFactor.ENFORCED_ROLE), roles(C));
        // the realm owner is in no org: never forced
        assertEquals("NONE", browser.login("owner@realm.test").stage());
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void turningOffLiftsEveryImpositionButKeepsTheOrgAdminsRequirement() {
        create(A);
        create(B);
        twoFactorService.setEnforced(realm, A, true, null);
        twoFactorService.setRequired(realm, B, true, null, false);
        put(true).then().statusCode(200);
        assertEquals(Set.of(TwoFactor.ENFORCED_ROLE), roles(A));
        assertEquals(Set.of(TwoFactor.ENFORCED_ROLE, TwoFactor.REQUIRED_ROLE), roles(B));

        put(false).then().statusCode(200).body("allOrganisations", equalTo(false));

        // A's own imposition from before is lifted too: one role, no memory of who set it
        assertEquals(Set.of(), roles(A));
        assertEquals(Set.of(TwoFactor.REQUIRED_ROLE), roles(B));
        assertEquals(null, testRealm.resource().toRepresentation().getAttributes().get(TwoFactor.ALL_ORGS_ATTRIBUTE));
        given().when().get(PATH).then().statusCode(200).body("allOrganisations", equalTo(false));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void aBusyOrgStopsTheCallWithA409NamingItAndTheSameCallFinishesTheJob() {
        create(A);
        create(B);
        try (HeldLocks ignored = locks.tryAcquire(LockRequest.org(realm, B, LockMode.EXCLUSIVE))) {
            put(true).then().statusCode(409).body("message", containsString(B));
        }
        // the attribute was written first: orgs created now are covered, A may or may not be mapped yet

        put(true).then().statusCode(200);
        assertEquals(Set.of(TwoFactor.ENFORCED_ROLE), roles(A));
        assertEquals(Set.of(TwoFactor.ENFORCED_ROLE), roles(B));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void twoTogglesNeverInterleave() {
        try (HeldLocks ignored = locks.tryAcquire(LockRequest.twoFactorRealm(realm))) {
            put(true).then().statusCode(409);
        }
        given().when().get(PATH).then().body("allOrganisations", equalTo(false));
    }

    @Test
    void anOrgCreatedAfterTheAttributeIsWrittenIsCoveredWhetherOrNotTheListingSawIt() {
        create(A);
        // the org is created right after the listing was read, so the toggle never sees it: it reads the attribute itself
        Mockito.doAnswer(invocation -> {
            List<String> listed = new ArrayList<>((List<String>) invocation.callRealMethod());
            Mockito.doCallRealMethod().when(orgs).names(Mockito.anyString());
            create(B);
            return listed;
        }).when(orgs).names(Mockito.anyString());

        twoFactorService.setAllOrganisations(realm, true, null);

        assertEquals(Set.of(TwoFactor.ENFORCED_ROLE), roles(A));
        assertEquals(Set.of(TwoFactor.ENFORCED_ROLE), roles(B));
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-" + A + ":org-admin")
    void anOrgAdminGets403() {
        given().when().get(PATH).then().statusCode(403);
        put(true).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "bob", roles = "org-" + A + ":org-owner")
    void anOwnerGets403() {
        given().when().get(PATH).then().statusCode(403);
        put(true).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void aMissingValueGets400() {
        given().contentType(ContentType.JSON).body(new TwoFactorAllOrganisationsRequest(null))
                .when().put(PATH).then().statusCode(400);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void aRealmWithoutSetupAnswers500WhenTurningOn() {
        TestRealm bare = TestRealm.create();
        try {
            Mockito.when(currentRealm.name()).thenReturn(bare.name());
            put(true).then().statusCode(500).body("message", containsString("no two-factor setup"));
            given().when().get(PATH).then().statusCode(200).body("allOrganisations", equalTo(false));
            put(false).then().statusCode(200);
        } finally {
            Mockito.when(currentRealm.name()).thenReturn(realm);
            bare.close();
        }
    }

    private void create(String org) {
        orgService.create(realm, new CreateOrgRequest(org, Set.of(), null, null));
    }

    private String member(String org, String username) {
        UserRepresentation user = BrowserLogin.user(username + "@" + org + ".test");
        testRealm.createUser(user);
        return memberService.add(realm, org, new AddMemberRequest(user.getEmail(), username, "Test")).id();
    }

    private static io.restassured.response.Response put(boolean value) {
        return given().contentType(ContentType.JSON).body(new TwoFactorAllOrganisationsRequest(value)).when().put(PATH);
    }

    private int sessions(String userId) {
        return testRealm.resource().users().get(userId).getUserSessions().size();
    }

    private Set<String> roles(String org) {
        String groupId = testRealm.resource().getGroupByPath("/" + org).getId();
        return testRealm.resource().groups().group(groupId).roles().realmLevel().listAll().stream()
                .map(role -> role.getName()).collect(Collectors.toSet());
    }
}
