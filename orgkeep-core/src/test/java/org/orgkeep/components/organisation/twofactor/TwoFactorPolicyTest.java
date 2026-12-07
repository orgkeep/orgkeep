package org.orgkeep.components.organisation.twofactor;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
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
import org.mockito.Mockito;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.TwoFactorService;
import org.orgkeep.api.events.TwoFactorPolicyChanged;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.TwoFactor;
import org.orgkeep.api.model.TwoFactorEnforcedRequest;
import org.orgkeep.api.model.TwoFactorRequiredRequest;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockMode;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.ResourceLocks;
import org.orgkeep.components.realm.twofactor.TwoFactorRealmSetup;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.web.CurrentRealm;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * HTTP-level tests of the policy of one organisation: GET / PUT /organisations/{org}/two-factor (org admins and the
 * realm owner) and PUT /admin/organisations/{org}/two-factor (realm owner). The role mapping is read back on the root
 * group /{org}. The logins these mappings cause are in TwoFactorLoginTest.
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TwoFactorPolicyTest {
    private static final String ORG = "it-tf-org";
    private static final String OTHER_ORG = "it-tf-other";
    private static final String BASE = "/api/organisations/{org}/two-factor";
    private static final String ADMIN_BASE = "/api/admin/organisations/{org}/two-factor";

    @Inject OrgService orgService;
    @Inject TwoFactorService twoFactorService;
    @Inject TwoFactorRealmSetup setup;
    @Inject ResourceLocks locks;
    @Inject EventBus eventBus;
    @InjectMock CurrentRealm currentRealm;

    private TestRealm testRealm;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
        setup.setup(testRealm.name());
    }

    @BeforeEach
    void stubCurrentRealm() {
        Mockito.when(currentRealm.name()).thenReturn(testRealm.name());
    }

    @AfterEach
    void cleanUp() {
        // the "all organisations" attribute may have been turned on by a test
        try {
            twoFactorService.setAllOrganisations(testRealm.name(), false, null);
        } catch (RuntimeException ignored) {
            // nothing to clean
        }
        for (String org : Set.of(ORG, OTHER_ORG)) {
            try {
                orgService.delete(testRealm.name(), org);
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
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    void orgAdminTurnsTheRequirementOnAndOff() {
        create(ORG);
        given().when().get(BASE, ORG).then().statusCode(200)
                .body("required", equalTo(false)).body("enforced", equalTo(false)).body("allOrganisations", equalTo(false));

        put(BASE, ORG, new TwoFactorRequiredRequest(true)).then().statusCode(200)
                .body("required", equalTo(true)).body("enforced", equalTo(false));
        assertEquals(Set.of(TwoFactor.REQUIRED_ROLE), rootRoles(ORG));
        given().when().get(BASE, ORG).then().statusCode(200).body("required", equalTo(true));

        put(BASE, ORG, new TwoFactorRequiredRequest(false)).then().statusCode(200)
                .body("required", equalTo(false));
        assertEquals(Set.of(), rootRoles(ORG));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void realmOwnerCanActAsAnOrgAdmin() {
        create(ORG);
        put(BASE, ORG, new TwoFactorRequiredRequest(true)).then().statusCode(200).body("required", equalTo(true));
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-" + OTHER_ORG + ":org-admin")
    void anAdminOfAnotherOrgGets403() {
        create(ORG);
        given().when().get(BASE, ORG).then().statusCode(403);
        put(BASE, ORG, new TwoFactorRequiredRequest(true)).then().statusCode(403);
        assertEquals(Set.of(), rootRoles(ORG));
    }

    @Test
    @TestSecurity(user = "bob", roles = "org-" + ORG + ":org-user")
    void aPlainMemberGets403() {
        create(ORG);
        given().when().get(BASE, ORG).then().statusCode(403);
        put(BASE, ORG, new TwoFactorRequiredRequest(true)).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    void anOrgAdminCannotImposeNorCallTheAdminEndpoints() {
        create(ORG);
        put(ADMIN_BASE, ORG, new TwoFactorEnforcedRequest(true)).then().statusCode(403);
        given().when().get("/api/admin/two-factor").then().statusCode(403);
        assertEquals(Set.of(), rootRoles(ORG));
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    void anOrgAdminCannotLiftWhatTheRealmOwnerImposed() {
        create(ORG);
        twoFactorService.setRequired(testRealm.name(), ORG, true, null, false);
        twoFactorService.setEnforced(testRealm.name(), ORG, true, null);

        put(BASE, ORG, new TwoFactorRequiredRequest(false)).then().statusCode(409)
                .body("message", containsString("imposed by your provider"));
        assertEquals(Set.of(TwoFactor.REQUIRED_ROLE, TwoFactor.ENFORCED_ROLE), rootRoles(ORG));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void realmOwnerImposesAndLiftsLeavingTheOrgAdminsRequirement() {
        create(ORG);
        put(BASE, ORG, new TwoFactorRequiredRequest(true)).then().statusCode(200);

        put(ADMIN_BASE, ORG, new TwoFactorEnforcedRequest(true)).then().statusCode(200)
                .body("required", equalTo(true)).body("enforced", equalTo(true));
        assertEquals(Set.of(TwoFactor.REQUIRED_ROLE, TwoFactor.ENFORCED_ROLE), rootRoles(ORG));

        put(ADMIN_BASE, ORG, new TwoFactorEnforcedRequest(false)).then().statusCode(200)
                .body("required", equalTo(true)).body("enforced", equalTo(false));
        assertEquals(Set.of(TwoFactor.REQUIRED_ROLE), rootRoles(ORG));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void realmOwnerCannotLiftOneOrgWhileAllOrganisationsIsOn() {
        create(ORG);
        twoFactorService.setAllOrganisations(testRealm.name(), true, null);

        given().when().get(BASE, ORG).then().statusCode(200)
                .body("enforced", equalTo(true)).body("allOrganisations", equalTo(true));
        put(ADMIN_BASE, ORG, new TwoFactorEnforcedRequest(false)).then().statusCode(409)
                .body("message", containsString("all organisations"));
        assertEquals(Set.of(TwoFactor.ENFORCED_ROLE), rootRoles(ORG));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void anUnknownOrgGets404AndAMissingValue400() {
        given().when().get(BASE, "no-such-org").then().statusCode(404);
        put(BASE, "no-such-org", new TwoFactorRequiredRequest(true)).then().statusCode(404);
        put(ADMIN_BASE, "no-such-org", new TwoFactorEnforcedRequest(true)).then().statusCode(404);

        create(ORG);
        put(BASE, ORG, new TwoFactorRequiredRequest(null)).then().statusCode(400);
        put(ADMIN_BASE, ORG, new TwoFactorEnforcedRequest(null)).then().statusCode(400);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void aRealmWithoutSetupAnswers500WhenTurningOnButCanStillTurnOff() {
        TestRealm bare = TestRealm.create();
        try {
            Mockito.when(currentRealm.name()).thenReturn(bare.name());
            orgService.create(bare.name(), new CreateOrgRequest(ORG, Set.of(), null, null));

            put(BASE, ORG, new TwoFactorRequiredRequest(true)).then().statusCode(500)
                    .body("message", containsString("no two-factor setup"));
            put(ADMIN_BASE, ORG, new TwoFactorEnforcedRequest(true)).then().statusCode(500);
            put(BASE, ORG, new TwoFactorRequiredRequest(false)).then().statusCode(200);
            assertEquals(Set.of(), rootRoles(bare, ORG));
        } finally {
            Mockito.when(currentRealm.name()).thenReturn(testRealm.name());
            bare.close();
        }
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void aBusyOrgAnswers409() {
        create(ORG);
        try (HeldLocks ignored = locks.tryAcquire(LockRequest.org(testRealm.name(), ORG, LockMode.EXCLUSIVE))) {
            // the lock is held by this thread: the call runs on another one, one try, no wait
            put(BASE, ORG, new TwoFactorRequiredRequest(true)).then().statusCode(409);
            put(ADMIN_BASE, ORG, new TwoFactorEnforcedRequest(true)).then().statusCode(409);
        }
        assertEquals(Set.of(), rootRoles(ORG));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void everyChangePublishesAnEventWithItsSource() throws Exception {
        create(ORG);
        BlockingQueue<TwoFactorPolicyChanged> events = new LinkedBlockingQueue<>();
        MessageConsumer<TwoFactorPolicyChanged> consumer =
                eventBus.consumer(TwoFactorPolicyChanged.ADDRESS, message -> events.offer(message.body()));
        try {
            put(BASE, ORG, new TwoFactorRequiredRequest(true)).then().statusCode(200);
            TwoFactorPolicyChanged first = events.poll(5, TimeUnit.SECONDS);
            assertNotNull(first);
            assertEquals(new TwoFactorPolicyChanged(testRealm.name(), ORG, true, false, "REALM_OWNER", null), first);

            put(ADMIN_BASE, ORG, new TwoFactorEnforcedRequest(true)).then().statusCode(200);
            TwoFactorPolicyChanged second = events.poll(5, TimeUnit.SECONDS);
            assertEquals(new TwoFactorPolicyChanged(testRealm.name(), ORG, true, true, "REALM_OWNER", null), second);
        } finally {
            consumer.unregister();
        }
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    void anOrgAdminChangeIsPublishedWithTheOrgAdminSource() throws Exception {
        create(ORG);
        BlockingQueue<TwoFactorPolicyChanged> events = new LinkedBlockingQueue<>();
        MessageConsumer<TwoFactorPolicyChanged> consumer =
                eventBus.consumer(TwoFactorPolicyChanged.ADDRESS, message -> events.offer(message.body()));
        try {
            put(BASE, ORG, new TwoFactorRequiredRequest(true)).then().statusCode(200);
            TwoFactorPolicyChanged event = events.poll(5, TimeUnit.SECONDS);
            assertNotNull(event);
            assertEquals("ORG_ADMIN", event.source());
        } finally {
            consumer.unregister();
        }
    }

    private void create(String org) {
        orgService.create(testRealm.name(), new CreateOrgRequest(org, Set.of(), null, null));
    }

    private static io.restassured.response.Response put(String path, String org, Object body) {
        return given().contentType(ContentType.JSON).body(body).when().put(path, org);
    }

    private Set<String> rootRoles(String org) {
        return rootRoles(testRealm, org);
    }

    private static Set<String> rootRoles(TestRealm realm, String org) {
        String groupId = realm.resource().getGroupByPath("/" + org).getId();
        return realm.resource().groups().group(groupId).roles().realmLevel().listAll().stream()
                .map(role -> role.getName()).collect(Collectors.toSet());
    }
}
