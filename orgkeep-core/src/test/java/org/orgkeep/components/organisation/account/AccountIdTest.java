package org.orgkeep.components.organisation.account;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.mockito.InjectSpy;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.Mockito;
import org.orgkeep.api.AccountIdService;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.ServiceAccountService;
import org.orgkeep.api.exceptions.AccountIdTakenException;
import org.orgkeep.api.exceptions.MemberNotFoundException;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.exceptions.ResourceBusyException;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateServiceAccountRequest;
import org.orgkeep.api.model.OrgMember;
import org.orgkeep.components.organisation.serviceaccount.ServiceAccounts;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import org.orgkeep.repository.keycloak.KeycloakUsers;
import org.orgkeep.web.CurrentRealm;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.hamcrest.Matchers.containsString;

/**
 * Account ids (#40): uniqueness (409, under the ACCOUNT_ID lock), the charset, the visibility blanking for an org
 * admin (see SuspensionViews), the clearing on member removal and org deletion, and the guard against a realm whose
 * user profile does not declare account-id. Security and status codes over REST, service-level checks (resumability,
 * uniqueness) through direct injection, mixed in one class like SuspensionsResourceTest / AccountSuspensionServiceTest
 * do for suspensions.
 * <p>
 * One realm for the whole class (@BeforeAll); the fixture (orgs "acme" and "globex", members, a service account) is
 * rebuilt before every test (@BeforeEach) and torn down after it (@AfterEach).
 */
@Slf4j
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AccountIdTest {
    private static final String ORG = "acme";
    private static final String OTHER_ORG = "globex";
    private static final String MEMBER_URL = "/api/admin/organisations/{org}/members/{userId}/account-id";
    private static final String SA_URL = "/api/admin/organisations/{org}/service-accounts/{sa}/account-id";
    private static final String PASSWORD = "token-test-password";

    @Inject RealmProvisioner realmProvisioner;
    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject ServiceAccountService serviceAccountService;
    @Inject AccountIdService accountIdService;
    @InjectMock CurrentRealm currentRealm;
    // spies call the real repositories, unless a test says otherwise
    @InjectSpy KeycloakUsers users;
    @InjectSpy KeycloakOrgs orgs;
    @InjectSpy ServiceAccounts serviceAccounts;

    @ConfigProperty(name = "quarkus.keycloak.admin-client.server-url")
    String keycloakUrl;

    private final ObjectMapper json = new ObjectMapper();
    private TestRealm testRealm;
    private String ownerId;
    private String paulId;
    private String ginaId;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
    }

    @BeforeEach
    void setUpFixture() {
        Mockito.when(currentRealm.name()).thenReturn(testRealm.name());
        realmProvisioner.ensureDefaults(testRealm.name());
        testRealm.declareAccountIdAttribute();
        orgService.create(testRealm.name(),
                new CreateOrgRequest(ORG, Set.of(), "olivia@acme.test", null, "Olivia", "Owner"));
        ownerId = userId("olivia@acme.test");
        paulId = memberService.add(testRealm.name(), ORG, new AddMemberRequest("paul@acme.test", "Paul", "Test")).id();
        serviceAccountService.create(testRealm.name(), ORG, new CreateServiceAccountRequest("batch", null, null));

        orgService.create(testRealm.name(),
                new CreateOrgRequest(OTHER_ORG, Set.of(), "gina@globex.test", null, "Gina", "Test"));
        ginaId = userId("gina@globex.test");
    }

    @AfterEach
    void cleanUp() {
        try {
            for (String org : List.of(ORG, OTHER_ORG)) {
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

    // ---- set, get, remove: realm owner

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void realmOwnerSetsAndRemovesTheAccountIdOfAMember() {
        setMemberAccountId(paulId, "C-42").then().statusCode(200).body("accountId", equalTo("C-42"));
        assertEquals("C-42", rawAccountId(paulId));

        given().when().get("/api/organisations/{org}/members", ORG)
                .then().statusCode(200)
                .body("items.find { it.id == '" + paulId + "' }.accountId", equalTo("C-42"));

        given().when().delete(MEMBER_URL, ORG, paulId).then().statusCode(200).body("accountId", nullValue());
        assertNull(rawAccountId(paulId));
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void realmOwnerSetsAndRemovesTheAccountIdOfAServiceAccount() {
        setServiceAccountAccountId("batch", "C-99").then().statusCode(200).body("accountId", equalTo("C-99"));

        given().when().get("/api/organisations/{org}/service-accounts", ORG)
                .then().statusCode(200)
                .body("find { it.name == 'batch' }.accountId", equalTo("C-99"));

        given().when().delete(SA_URL, ORG, "batch").then().statusCode(200).body("accountId", nullValue());
    }

    // the USER lock is picked from the service account resolved before the lock; if it were deleted and recreated
    // under the same name in between, that lock would cover the stale, already-gone user, not the new one
    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void serviceAccountRecreatedBetweenTheFirstResolveAndTheLockGets409() {
        ServiceAccounts.Resolved real = serviceAccounts.resolve(testRealm.name(), ORG, "batch");
        UserRepresentation recreatedUser = new UserRepresentation();
        recreatedUser.setId("00000000-0000-0000-0000-0000000000ff");
        ServiceAccounts.Resolved recreated = new ServiceAccounts.Resolved(real.client(), recreatedUser);
        Mockito.doReturn(real).doReturn(recreated)
                .when(serviceAccounts).resolve(testRealm.name(), ORG, "batch");

        setServiceAccountAccountId("batch", "C-42").then().statusCode(409)
                .body("message", equalTo(ResourceBusyException.MESSAGE));
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void settingTheSameValueAgainIsIdempotent() {
        setMemberAccountId(paulId, "C-42").then().statusCode(200);
        setMemberAccountId(paulId, "C-42").then().statusCode(200).body("accountId", equalTo("C-42"));
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void removingAnUnsetAccountIdIsIdempotent() {
        given().when().delete(MEMBER_URL, ORG, paulId).then().statusCode(200).body("accountId", nullValue());
    }

    // ---- uniqueness

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void sameValueOnAnotherMemberOfTheSameOrgGets409WithANeutralMessage() {
        setMemberAccountId(paulId, "C-42").then().statusCode(200);

        setMemberAccountId(ownerId, "C-42").then().statusCode(409)
                .body("message", not(containsString(paulId)));
        assertNull(rawAccountId(ownerId));
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void sameValueOnAMemberOfAnotherOrgGets409() {
        setMemberAccountId(paulId, "C-42").then().statusCode(200);

        given().contentType(ContentType.JSON).body(Map.of("accountId", "C-42"))
                .when().put(MEMBER_URL, OTHER_ORG, ginaId).then().statusCode(409);
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void sameValueOnAServiceAccountGets409() {
        setMemberAccountId(paulId, "C-42").then().statusCode(200);

        setServiceAccountAccountId("batch", "C-42").then().statusCode(409);
    }

    // Keycloak's users?q=...&exact=true compares attribute values case-insensitively (measured): a value differing
    // only by case is still "taken", so the lock on the value must key on the same case-insensitive identity
    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void sameValueInAnotherCaseGets409() {
        setMemberAccountId(paulId, "C-42").then().statusCode(200);

        setMemberAccountId(ownerId, "c-42").then().statusCode(409);
        assertNull(rawAccountId(ownerId));
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void afterRemovalAnotherUserCanTakeTheValue() {
        setMemberAccountId(paulId, "C-42").then().statusCode(200);
        given().when().delete(MEMBER_URL, ORG, paulId).then().statusCode(200);

        setMemberAccountId(ownerId, "C-42").then().statusCode(200);
    }

    // ---- charset (decision 10)

    @ParameterizedTest
    @ValueSource(strings = {"has space", "has/slash", "has\"quote", "has\nnewline", "has\ttab"})
    @TestSecurity(user = "boss", roles = "realm-owner")
    void invalidCharsetIsRefusedOnAMember(String value) {
        setMemberAccountId(paulId, value).then().statusCode(400);
        assertNull(rawAccountId(paulId));
    }

    @ParameterizedTest
    @ValueSource(strings = {"has space", "has/slash", "has\"quote"})
    @TestSecurity(user = "boss", roles = "realm-owner")
    void invalidCharsetIsRefusedOnAServiceAccount(String value) {
        setServiceAccountAccountId("batch", value).then().statusCode(400);
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void tooLongValueGets400() {
        setMemberAccountId(paulId, "x".repeat(256)).then().statusCode(400);
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void maximumLengthValueIsAccepted() {
        setMemberAccountId(paulId, "x".repeat(255)).then().statusCode(200);
    }

    // a colon and other URL-significant characters are allowed (only space and / are refused, decision 10): found
    // by the uniqueness check and by the lookup, whose path the test client encodes
    @ParameterizedTest
    @ValueSource(strings = {"acct:42", "has?question", "has#hash", "has%percent", "has+plus"})
    @TestSecurity(user = "boss", roles = "realm-owner")
    void urlSignificantCharsetValuesAreAcceptedFoundByUniquenessAndLookup(String value) {
        setMemberAccountId(paulId, value).then().statusCode(200).body("accountId", equalTo(value));

        setServiceAccountAccountId("batch", value).then().statusCode(409);

        given().when().get("/api/admin/accounts/{accountId}", value).then().statusCode(200)
                .body("userId", equalTo(paulId));
    }

    // ---- concurrency: two writes of the same value on two users (SeatsLockTest pattern)

    // the second thread writes a different case of the same value ("c-42" vs "C-42"): the lock key must be
    // case-insensitive, like Keycloak's own uniqueness check, or this would run concurrently instead of serialising
    @Test
    void settingTheSameValueOnTwoUsersIsSerialised() throws Exception {
        CountDownLatch insideWrite = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Mockito.doAnswer(invocation -> {
                    insideWrite.countDown();
                    release.await();
                    return invocation.callRealMethod();
                })
                .doCallRealMethod()
                .when(users).setAttributes(anyString(), anyString(), anyMap());

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<OrgMember> first = executor.submit(
                    () -> accountIdService.setMemberAccountId(testRealm.name(), ORG, paulId, "C-42"));
            assertTrue(insideWrite.await(30, TimeUnit.SECONDS));

            assertThrowsExactly(org.orgkeep.api.exceptions.ResourceBusyException.class,
                    () -> accountIdService.setMemberAccountId(testRealm.name(), ORG, ownerId, "c-42"));

            release.countDown();
            assertEquals("C-42", first.get(30, TimeUnit.SECONDS).accountId());
        } finally {
            release.countDown();
            executor.shutdownNow();
        }

        // released: the second now gets a straightforward 409 (the value is taken, not "change in progress")
        assertThrowsExactly(AccountIdTakenException.class,
                () -> accountIdService.setMemberAccountId(testRealm.name(), ORG, ownerId, "c-42"));
    }

    // ---- visibility: org admin and org owner never see it, the realm owner does

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void realmOwnerSeesTheAccountIdOnEveryReadPath() {
        setMemberAccountId(paulId, "C-42").then().statusCode(200);
        setServiceAccountAccountId("batch", "C-99").then().statusCode(200);

        given().when().get("/api/organisations/{org}/members", ORG).then().statusCode(200)
                .body("items.find { it.id == '" + paulId + "' }.accountId", equalTo("C-42"));
        given().when().get("/api/organisations/{org}/service-accounts", ORG).then().statusCode(200)
                .body("find { it.name == 'batch' }.accountId", equalTo("C-99"));
        given().when().get("/api/organisations/{org}/service-accounts/{sa}", ORG, "batch").then().statusCode(200)
                .body("accountId", equalTo("C-99"));
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void orgAdminNeverSeesTheAccountId() {
        setAsRealmOwner(paulId, "C-42");
        serviceAccountAsRealmOwner("batch", "C-99");

        given().when().get("/api/organisations/{org}/members", ORG).then().statusCode(200)
                .body("items.find { it.id == '" + paulId + "' }.accountId", nullValue());
        given().when().get("/api/organisations/{org}/service-accounts", ORG).then().statusCode(200)
                .body("find { it.name == 'batch' }.accountId", nullValue());
        given().when().get("/api/organisations/{org}/service-accounts/{sa}", ORG, "batch").then().statusCode(200)
                .body("accountId", nullValue());
    }

    @Test
    @TestSecurity(user = "bob", roles = {"org-acme:org-owner", "org-acme:org-admin"})
    void orgOwnerNeverSeesTheAccountId() {
        setAsRealmOwner(paulId, "C-42");

        given().when().get("/api/organisations/{org}/members", ORG).then().statusCode(200)
                .body("items.find { it.id == '" + paulId + "' }.accountId", nullValue());
    }

    // the OrgMember returned directly by an org admin's own write (not just a list/get) stays blanked too
    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    @OidcSecurity(claims = @Claim(key = "sub", value = "alice-id"))
    void orgAdminSeesNoAccountIdOnTheMemberReturnedBySetEnabled() {
        setAsRealmOwner(paulId, "C-42");

        given().contentType(ContentType.JSON).body(Map.of("enabled", false))
                .when().put("/api/organisations/{org}/members/{userId}/enabled", ORG, paulId)
                .then().statusCode(200)
                .body("accountId", nullValue());
    }

    // ---- lifecycle: cleared with the org link

    @Test
    void removingAMemberClearsItsAccountId() {
        accountIdService.setMemberAccountId(testRealm.name(), ORG, paulId, "C-42");

        memberService.remove(testRealm.name(), ORG, paulId);

        assertNull(rawAccountId(paulId));
        // another user can now take the value
        accountIdService.setMemberAccountId(testRealm.name(), ORG, ownerId, "C-42");
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void lookupAnswers404AfterTheMemberIsRemovedFromItsOrg() {
        accountIdService.setMemberAccountId(testRealm.name(), ORG, paulId, "C-42");
        memberService.remove(testRealm.name(), ORG, paulId);

        given().when().get("/api/admin/accounts/{accountId}", "C-42").then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void lookupAnswers404AfterTheOrgIsDeleted() {
        accountIdService.setMemberAccountId(testRealm.name(), ORG, paulId, "C-42");
        orgService.delete(testRealm.name(), ORG);

        given().when().get("/api/admin/accounts/{accountId}", "C-42").then().statusCode(404);
    }

    @Test
    void aMemberAddedBackHasNoAccountId() {
        accountIdService.setMemberAccountId(testRealm.name(), ORG, paulId, "C-42");
        memberService.remove(testRealm.name(), ORG, paulId);

        OrgMember added = memberService.add(testRealm.name(), ORG, new AddMemberRequest("paul@acme.test", "Paul", "Test"));

        assertNull(added.accountId());
    }

    // a failure between the account id being cleared and the membership leaving: the attribute is already gone,
    // the same call again finishes removing the membership
    @Test
    void removalIsResumedAfterAFailureBetweenClearingAndLeaving() {
        accountIdService.setMemberAccountId(testRealm.name(), ORG, paulId, "C-42");
        Mockito.doThrow(new IllegalStateException("Keycloak unavailable"))
                .doCallRealMethod()
                .when(orgs).removeMember(anyString(), anyString(), anyString());

        assertThrows(IllegalStateException.class, () -> memberService.remove(testRealm.name(), ORG, paulId));
        assertNull(rawAccountId(paulId), "already cleared");

        memberService.remove(testRealm.name(), ORG, paulId);
        assertThrowsExactly(MemberNotFoundException.class,
                () -> memberService.remove(testRealm.name(), ORG, paulId));
    }

    @Test
    void deletingTheOrgClearsTheAccountIdOfItsPersonMembers() {
        accountIdService.setMemberAccountId(testRealm.name(), ORG, paulId, "C-42");
        accountIdService.setMemberAccountId(testRealm.name(), ORG, ownerId, "C-43");

        orgService.delete(testRealm.name(), ORG);

        assertNull(rawAccountId(paulId));
        assertNull(rawAccountId(ownerId));
    }

    @Test
    void deletingAServiceAccountFreesItsValue() {
        accountIdService.setServiceAccountAccountId(testRealm.name(), ORG, "batch", "C-99");

        serviceAccountService.delete(testRealm.name(), ORG, "batch");

        assertDoesNotThrow(() -> accountIdService.setMemberAccountId(testRealm.name(), ORG, paulId, "C-99"));
    }

    // ---- Account API: the user cannot change it themselves (admin-only in the user profile)

    @Test
    void selfEditOfTheAccountIdIsRefusedAndChangesNothing() throws Exception {
        accountIdService.setMemberAccountId(testRealm.name(), ORG, paulId, "C-42");
        enablePasswordGrant();
        setPassword(paulId);

        String accessToken = json.readTree(passwordGrant("paul@acme.test").body())
                .path("access_token").asText();
        HttpResponse<String> selfEdit = setAccountAttribute(accessToken, "account-id", "paul-set-this-himself");

        assertEquals(400, selfEdit.statusCode());
        assertEquals("C-42", rawAccountId(paulId), "self-edit changed nothing");
    }

    // ---- forbidden / not found

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void orgAdminGets403OnEveryEndpoint() {
        setMemberAccountId(paulId, "C-42").then().statusCode(403);
        given().when().delete(MEMBER_URL, ORG, paulId).then().statusCode(403);
        setServiceAccountAccountId("batch", "C-42").then().statusCode(403);
        given().when().delete(SA_URL, ORG, "batch").then().statusCode(403);
    }

    @Test
    void anonymousGets401OnEveryEndpoint() {
        given().contentType(ContentType.JSON).body(Map.of("accountId", "C-42"))
                .when().put(MEMBER_URL, ORG, paulId).then().statusCode(401);
        given().when().delete(MEMBER_URL, ORG, paulId).then().statusCode(401);
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void unknownOrgGets404() {
        setMemberAccountId("nope", paulId, "C-42").then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void unknownUserGets404() {
        setMemberAccountId("00000000-0000-0000-0000-000000000000", "C-42").then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void memberOfAnotherOrgGets404() {
        given().contentType(ContentType.JSON).body(Map.of("accountId", "C-42"))
                .when().put(MEMBER_URL, ORG, ginaId).then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void serviceAccountUserOnTheMembersPathGets404() {
        String saUserId = serviceAccountService.get(testRealm.name(), ORG, "batch").userId();

        setMemberAccountId(saUserId, "C-42").then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void unknownServiceAccountGets404() {
        setServiceAccountAccountId("nope", "C-42").then().statusCode(404);
    }

    // ---- guard: a realm whose user profile does not declare account-id

    @Test
    void guardRefusesARealmWithoutTheDeclaration() {
        testRealm.removeAccountIdAttribute();

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> accountIdService.setMemberAccountId(testRealm.name(), ORG, paulId, "C-42"));
        assertTrue(refused.getMessage().contains(testRealm.name()));
        assertNull(rawAccountId(paulId));
    }

    // ---- helpers

    private Response setMemberAccountId(String userId, String accountId) {
        return setMemberAccountId(ORG, userId, accountId);
    }

    private Response setMemberAccountId(String org, String userId, String accountId) {
        return given().contentType(ContentType.JSON).body(Map.of("accountId", accountId))
                .when().put(MEMBER_URL, org, userId);
    }

    private Response setServiceAccountAccountId(String sa, String accountId) {
        return given().contentType(ContentType.JSON).body(Map.of("accountId", accountId))
                .when().put(SA_URL, ORG, sa);
    }

    private void setAsRealmOwner(String userId, String accountId) {
        accountIdService.setMemberAccountId(testRealm.name(), ORG, userId, accountId);
    }

    private void serviceAccountAsRealmOwner(String sa, String accountId) {
        accountIdService.setServiceAccountAccountId(testRealm.name(), ORG, sa, accountId);
    }

    private String rawAccountId(String userId) {
        return testRealm.resource().users().get(userId).toRepresentation().firstAttribute("account-id");
    }

    private String userId(String email) {
        return testRealm.resource().users().searchByEmail(email, true).getFirst().getId();
    }

    // ---- Account API helpers (as SuspensionsResourceTest)

    private void enablePasswordGrant() {
        var clientsResource = testRealm.resource().clients();
        String uuid = clientsResource.findByClientId(testRealm.name()).get(0).getId();
        var client = clientsResource.get(uuid).toRepresentation();
        client.setDirectAccessGrantsEnabled(true);
        clientsResource.get(uuid).update(client);
    }

    private void setPassword(String userId) {
        var userResource = testRealm.resource().users().get(userId);
        CredentialRepresentation credential = new CredentialRepresentation();
        credential.setType(CredentialRepresentation.PASSWORD);
        credential.setValue(PASSWORD);
        credential.setTemporary(false);
        userResource.resetPassword(credential);
        UserRepresentation user = userResource.toRepresentation();
        user.setRequiredActions(List.of());
        user.setEmailVerified(true);
        userResource.update(user);
    }

    private HttpResponse<String> passwordGrant(String username) throws Exception {
        return post("/protocol/openid-connect/token", Map.of("grant_type", "password", "client_id", testRealm.name(),
                "username", username, "password", PASSWORD, "scope", "openid"));
    }

    private HttpResponse<String> setAccountAttribute(String bearerToken, String name, String value) throws Exception {
        HttpResponse<String> current = get("/account", bearerToken);
        ObjectNode body = (ObjectNode) json.readTree(current.body().isBlank() ? "{}" : current.body());
        ObjectNode attributes = body.has("attributes") && body.get("attributes").isObject()
                ? (ObjectNode) body.get("attributes") : json.createObjectNode();
        attributes.putArray(name).add(value);
        body.set("attributes", attributes);
        HttpRequest request = HttpRequest.newBuilder(URI.create(keycloakUrl + "/realms/" + testRealm.name() + "/account"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + bearerToken)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        return send(request);
    }

    private HttpResponse<String> get(String path, String bearerToken) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(keycloakUrl + "/realms/" + testRealm.name() + path))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + bearerToken)
                .GET()
                .build();
        return send(request);
    }

    private HttpResponse<String> post(String path, Map<String, String> form) throws Exception {
        String body = form.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest request = HttpRequest.newBuilder(URI.create(keycloakUrl + "/realms/" + testRealm.name() + path))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return send(request);
    }

    private static HttpResponse<String> send(HttpRequest request) throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
