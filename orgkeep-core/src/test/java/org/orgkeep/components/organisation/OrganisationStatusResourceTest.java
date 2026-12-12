package org.orgkeep.components.organisation;

import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.fixtures.SyncOrgService;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.web.CurrentRealm;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mockito.Mockito;

import java.util.Set;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;

/**
 * HTTP-level tests of GET /organisations/{org}/status (org admins and the realm owner). The progress of a running
 * operation is checked by OrgOperationTest, on the service.
 * <p>
 * Same fixtures as SeatsTest: one realm for the whole class, the org deleted after each test.
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OrganisationStatusResourceTest {
    private static final String ORG = "it-status-org";
    private static final String OTHER_ORG = "it-status-other-org";
    // quarkus.rest.path=/api: RestAssured only knows the root path of the HTTP server, the prefix is in the URL
    private static final String STATUS = "/api/organisations/{org}/status";

    @Inject SyncOrgService orgService;
    @InjectMock CurrentRealm currentRealm;

    private TestRealm testRealm;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
    }

    @BeforeEach
    void stubCurrentRealm() {
        Mockito.when(currentRealm.name()).thenReturn(testRealm.name());
    }

    @AfterEach
    void cleanUp() {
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
    @TestSecurity(user = "owner", roles = "realm-owner")
    void realmOwnerReadsAnEnabledOrgWithoutOperation() {
        create();

        given().when().get(STATUS, ORG)
                .then().statusCode(200)
                .body("enabled", equalTo(true))
                .body("operation", nullValue());
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    void orgAdminReadsItsOrg() {
        create();

        given().when().get(STATUS, ORG)
                .then().statusCode(200)
                .body("enabled", equalTo(true));
    }

    @Test
    // org-owner includes org-admin in Keycloak (composite): a real token carries both
    @TestSecurity(user = "bob", roles = {"org-" + ORG + ":org-owner", "org-" + ORG + ":org-admin"})
    void orgOwnerReadsItsOrg() {
        create();

        given().when().get(STATUS, ORG)
                .then().statusCode(200)
                .body("enabled", equalTo(true));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void aDisabledOrgWhoseOperationEndedHasNoOperation() {
        create();
        orgService.setEnabled(testRealm.name(), ORG, false);

        given().when().get(STATUS, ORG)
                .then().statusCode(200)
                .body("enabled", equalTo(false))
                .body("operation", nullValue());
    }

    @Test
    @TestSecurity(user = "carol", roles = "org-" + ORG + ":org-user")
    void orgUserGets403() {
        given().when().get(STATUS, ORG)
                .then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "mallory", roles = "org-" + OTHER_ORG + ":org-admin")
    void adminOfAnotherOrgGets403() {
        given().when().get(STATUS, ORG)
                .then().statusCode(403);
    }

    @Test
    void noIdentityGets401() {
        given().when().get(STATUS, ORG)
                .then().statusCode(401);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void unknownOrgGets404() {
        given().when().get(STATUS, "unknown-org")
                .then().statusCode(404);
    }

    private void create() {
        orgService.create(testRealm.name(), new CreateOrgRequest(ORG, Set.of(), null, null));
    }
}
