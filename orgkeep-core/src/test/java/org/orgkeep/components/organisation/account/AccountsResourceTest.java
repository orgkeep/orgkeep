package org.orgkeep.components.organisation.account;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.representations.idm.UserRepresentation;
import org.mockito.Mockito;
import org.orgkeep.api.AccountIdService;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.ServiceAccountService;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateServiceAccountRequest;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.web.CurrentRealm;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;

/**
 * GET /admin/accounts/{accountId}: finds the holder of an account id. The 409 (held by several users) and the
 * "holder in no organisation" 404 are only reachable by writing a user attribute directly, bypassing Orgkeep, as
 * the console would.
 */
@Slf4j
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AccountsResourceTest {
    private static final String ORG = "acme";
    private static final String LOOKUP_URL = "/api/admin/accounts/{accountId}";

    @Inject RealmProvisioner realmProvisioner;
    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject ServiceAccountService serviceAccountService;
    @Inject AccountIdService accountIdService;
    @InjectMock CurrentRealm currentRealm;

    private TestRealm testRealm;
    private String paulId;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
    }

    @BeforeEach
    void setUpFixture() {
        Mockito.when(currentRealm.name()).thenReturn(testRealm.name());
        realmProvisioner.ensureDefaults(testRealm.name());
        testRealm.declareAccountIdAttribute();
        orgService.create(testRealm.name(), new CreateOrgRequest(ORG, Set.of(), null, null));
        paulId = memberService.add(testRealm.name(), ORG, new AddMemberRequest("paul@acme.test", "Paul", "Test")).id();
        serviceAccountService.create(testRealm.name(), ORG, new CreateServiceAccountRequest("batch", null, null));
    }

    @AfterEach
    void cleanUp() {
        try {
            orgService.delete(testRealm.name(), ORG);
        } catch (OrgNotFoundException ignored) {
            // not created by this test
        }
        testRealm.resource().users().list(0, 1000)
                .forEach(user -> testRealm.resource().users().get(user.getId()).remove());
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void findsAMember() {
        accountIdService.setMemberAccountId(testRealm.name(), ORG, paulId, "C-42");

        given().when().get(LOOKUP_URL, "C-42").then().statusCode(200)
                .body("accountId", equalTo("C-42"))
                .body("organisation", equalTo(ORG))
                .body("userId", equalTo(paulId))
                .body("serviceAccount", nullValue());
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void findsAServiceAccount() {
        accountIdService.setServiceAccountAccountId(testRealm.name(), ORG, "batch", "C-99");

        given().when().get(LOOKUP_URL, "C-99").then().statusCode(200)
                .body("organisation", equalTo(ORG))
                .body("serviceAccount", equalTo("batch"));
    }

    // Keycloak's users?q=...&exact=true matches case-insensitively (measured): the lookup still answers the value
    // as it is actually stored, not the case the caller searched with
    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void lookupIsCaseInsensitiveAndReturnsTheStoredCase() {
        accountIdService.setMemberAccountId(testRealm.name(), ORG, paulId, "C-42");

        given().when().get(LOOKUP_URL, "c-42").then().statusCode(200)
                .body("accountId", equalTo("C-42"));
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void unknownValueGets404() {
        given().when().get(LOOKUP_URL, "nope").then().statusCode(404);
    }

    // only reachable by setting the attribute directly, bypassing Orgkeep (which always clears it with the org link)
    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void holderInNoOrganisationGets404LikeAnUnknownValue() {
        String outsiderId = createOutsider("outsider@acme.test");
        setRawAccountId(outsiderId, "C-77");

        given().when().get(LOOKUP_URL, "C-77").then().statusCode(404);
    }

    // only reachable through the console: Orgkeep itself always checks uniqueness first
    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void duplicateSetThroughTheConsoleGets409() {
        setRawAccountId(paulId, "C-42");
        String otherId = memberService.add(testRealm.name(), ORG, new AddMemberRequest("gina@acme.test", "Gina", "Test")).id();
        setRawAccountId(otherId, "C-42");

        given().when().get(LOOKUP_URL, "C-42").then().statusCode(409);
    }

    @Test
    @TestSecurity(user = "boss", roles = "realm-owner")
    void invalidValueInThePathGets400() {
        given().when().get(LOOKUP_URL, "has space").then().statusCode(400);
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void orgAdminGets403() {
        given().when().get(LOOKUP_URL, "C-42").then().statusCode(403);
    }

    // ---- helpers

    private String createOutsider(String email) {
        UserRepresentation user = new UserRepresentation();
        user.setUsername(email);
        user.setEmail(email);
        user.setEnabled(true);
        return testRealm.createUser(user);
    }

    private void setRawAccountId(String userId, String value) {
        var userResource = testRealm.resource().users().get(userId);
        UserRepresentation user = userResource.toRepresentation();
        Map<String, List<String>> attributes = user.getAttributes() == null ? new HashMap<>() : new HashMap<>(user.getAttributes());
        attributes.put("account-id", List.of(value));
        user.setAttributes(attributes);
        userResource.update(user);
    }
}
