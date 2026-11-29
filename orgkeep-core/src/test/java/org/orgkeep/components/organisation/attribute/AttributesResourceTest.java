package org.orgkeep.components.organisation.attribute;

import org.orgkeep.api.ExposedAttributeService;
import org.orgkeep.api.OrgAttributeService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.model.CreateOrgRequest;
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
import static org.hamcrest.Matchers.hasSize;

/**
 * HTTP-level tests of GET /organisations/{org}/attributes: an org admin (owners too) reads only the exposed keys
 * of its own org, the realm owner reads them too (ADMINISTER_ORG), an admin of another org gets 403.
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttributesResourceTest {
    private static final String ORG = "it-exposed-org";
    private static final String OTHER_ORG = "it-exposed-other-org";
    private static final String BASE = "/api/organisations";

    @Inject OrgService orgService;
    @Inject OrgAttributeService attributeService;
    @Inject ExposedAttributeService exposedAttributeService;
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
        exposedAttributeService.update(testRealm.name(), Set.of());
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
    void orgAdminSeesOnlyExposedKeys() {
        create();
        attributeService.set(testRealm.name(), ORG, "customer_id", "C-42");
        attributeService.set(testRealm.name(), ORG, "contract_ref", "REF-1");
        exposedAttributeService.update(testRealm.name(), Set.of("customer_id"));

        given().when().get(BASE + "/{org}/attributes", ORG)
                .then().statusCode(200)
                .body("", hasSize(1))
                .body("[0].key", equalTo("customer_id"))
                .body("[0].value", equalTo("C-42"))
                .body("[0].exposed", equalTo(true));
    }

    @Test
    @TestSecurity(user = "bob", roles = {"org-" + ORG + ":org-owner", "org-" + ORG + ":org-admin"})
    void ownerSeesExposedKeysToo() {
        create();
        attributeService.set(testRealm.name(), ORG, "customer_id", "C-42");
        exposedAttributeService.update(testRealm.name(), Set.of("customer_id"));

        given().when().get(BASE + "/{org}/attributes", ORG).then().statusCode(200).body("", hasSize(1));
    }

    @Test
    @TestSecurity(user = "mallory", roles = "org-" + OTHER_ORG + ":org-admin")
    void adminOfAnotherOrgGets403() {
        create();

        given().when().get(BASE + "/{org}/attributes", ORG).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "carol", roles = "org-" + ORG + ":org-user")
    void plainOrgUserGets403() {
        create();

        given().when().get(BASE + "/{org}/attributes", ORG).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void realmOwnerGets200() {
        create();
        attributeService.set(testRealm.name(), ORG, "customer_id", "C-42");
        exposedAttributeService.update(testRealm.name(), Set.of("customer_id"));

        given().when().get(BASE + "/{org}/attributes", ORG).then().statusCode(200).body("", hasSize(1));
    }

    @Test
    void anonymousGets401() {
        given().when().get(BASE + "/{org}/attributes", ORG).then().statusCode(401);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void unknownOrgReturns404() {
        given().when().get(BASE + "/{org}/attributes", "unknown-org").then().statusCode(404);
    }

    private void create() {
        orgService.create(testRealm.name(), new CreateOrgRequest(ORG, Set.of(), null, null));
    }
}
