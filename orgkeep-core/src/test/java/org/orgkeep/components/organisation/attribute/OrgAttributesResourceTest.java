package org.orgkeep.components.organisation.attribute;

import org.orgkeep.api.OrgService;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.OrgAttributes;
import org.orgkeep.api.model.UpdateOrgAttributeRequest;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.repository.keycloak.KeycloakGroups;
import org.orgkeep.web.CurrentRealm;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.mockito.InjectSpy;
import io.quarkus.test.security.TestSecurity;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.keycloak.representations.idm.OrganizationRepresentation;
import org.mockito.Mockito;

import java.util.List;
import java.util.Set;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * HTTP-level tests of /admin/organisations/{org}/attributes (realm owner only). Checks that a write lands both on
 * the Keycloak Organization (source of truth) and its mirror on /{org} (read by RestAssured through raw admin
 * client calls below, not through the service): the point of this test is the storage, not just the HTTP answer.
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OrgAttributesResourceTest {
    private static final String ORG = "it-attrs-org";
    private static final String OTHER_ORG = "it-attrs-other-org";
    private static final String BASE = "/api/admin/organisations";
    private static final String ORG_ADMIN_BASE = "/api/organisations";

    @Inject OrgService orgService;
    @InjectMock CurrentRealm currentRealm;
    @InjectSpy KeycloakGroups groups;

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
    void putThenGetSetsBothTheOrganizationAndTheMirror() {
        create();

        put("customer_id", "C-42").then().statusCode(200)
                .body("key", equalTo("customer_id"))
                .body("value", equalTo("C-42"))
                .body("exposed", equalTo(false));

        given().when().get(BASE + "/{org}/attributes", ORG)
                .then().statusCode(200)
                .body("[0].key", equalTo("customer_id"))
                .body("[0].value", equalTo("C-42"));
        assertEquals("C-42", organizationAttribute("customer_id"));
        assertEquals("C-42", mirrorAttribute("customer_id"));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void puttingAgainReplacesTheValueOnBoth() {
        create();
        put("customer_id", "C-42");

        put("customer_id", "C-43").then().statusCode(200).body("value", equalTo("C-43"));

        assertEquals("C-43", organizationAttribute("customer_id"));
        assertEquals("C-43", mirrorAttribute("customer_id"));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void deleteRemovesFromBoth() {
        create();
        put("customer_id", "C-42");

        given().when().delete(BASE + "/{org}/attributes/{key}", ORG, "customer_id").then().statusCode(204);

        assertEquals(null, organizationAttribute("customer_id"));
        assertEquals(null, mirrorAttribute("customer_id"));
        given().when().get(BASE + "/{org}/attributes", ORG).then().statusCode(200).body("", empty());
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void deletingAnAbsentKeyIsIdempotent() {
        create();

        given().when().delete(BASE + "/{org}/attributes/{key}", ORG, "customer_id").then().statusCode(204);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Customer", "customer-id", "_x", "x_", "abcdefghijabcdefghijabcdefghijabcdefghijx", "a:b"})
    @TestSecurity(user = "owner", roles = "realm-owner")
    void invalidKeyReturns400(String key) {
        create();
        given().contentType(ContentType.JSON).body(new UpdateOrgAttributeRequest("value"))
                .when().put(BASE + "/{org}/attributes/{key}", ORG, key)
                .then().statusCode(400);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void invalidValuesReturn400() {
        create();
        for (String value : List.of("", "\"quoted\"", "line\nbreak", "tab\tchar", "x".repeat(256))) {
            given().contentType(ContentType.JSON).body(new UpdateOrgAttributeRequest(value))
                    .when().put(BASE + "/{org}/attributes/{key}", ORG, "customer_id")
                    .then().statusCode(400);
        }
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void aValueOf255CharactersIsAccepted() {
        create();
        put("customer_id", "x".repeat(255)).then().statusCode(200);
    }

    // a space and a "/" are fine for an org attribute value (only account ids refuse them, slice 2)
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void aSpaceAndASlashAreAccepted() {
        create();
        put("customer_id", "has a space").then().statusCode(200);
        put("contract_ref", "a/b/c").then().statusCode(200);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void the21stDistinctKeyIsRefusedAndNothingIsWritten() {
        create();
        for (int i = 0; i < 20; i++) {
            put("key" + i, "v" + i).then().statusCode(200);
        }

        put("key20", "v20").then().statusCode(409);

        given().when().get(BASE + "/{org}/attributes", ORG).then().statusCode(200).body("", hasSize(20));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void replacingOneOfTheTwentyStillWorks() {
        create();
        for (int i = 0; i < 20; i++) {
            put("key" + i, "v" + i).then().statusCode(200);
        }

        put("key0", "new-value").then().statusCode(200).body("value", equalTo("new-value"));
    }

    // Orgkeep's own attributes (kebab-case) never count towards the limit, and are never listed as integrator attributes
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void orgkeepsOwnAttributesDoNotCountAndAreNeverListed() {
        given().contentType(ContentType.JSON)
                .body(new CreateOrgRequest(ORG, Set.of(), null, null, null, null, 5, null))
                .when().post(BASE).then().statusCode(201);

        put("customer_id", "C-42").then().statusCode(200);

        given().when().get(BASE + "/{org}/attributes", ORG).then().statusCode(200)
                .body("", hasSize(1))
                .body("[0].key", equalTo("customer_id"));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void unknownOrgReturns404() {
        put("customer_id", "C-42", "unknown-org").then().statusCode(404);
        given().when().get(BASE + "/{org}/attributes", "unknown-org").then().statusCode(404);
        given().when().delete(BASE + "/{org}/attributes/{key}", "unknown-org", "customer_id").then().statusCode(404);
    }

    // ---- forbidden

    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    void putByOrgAdminOfTheSameOrgReturns403() {
        put("customer_id", "C-42").then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "bob", roles = "org-" + ORG + ":org-owner")
    void putByOwnerOfTheSameOrgReturns403() {
        put("customer_id", "C-42").then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    void deleteByOrgAdminReturns403() {
        given().when().delete(BASE + "/{org}/attributes/{key}", ORG, "customer_id").then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    void getByOrgAdminOnTheAdminEndpointReturns403() {
        given().when().get(BASE + "/{org}/attributes", ORG).then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "mallory", roles = "org-" + OTHER_ORG + ":org-admin")
    void putByAdminOfAnotherOrgReturns403() {
        put("customer_id", "C-42").then().statusCode(403);
    }

    @Test
    void putWithoutTokenReturns401() {
        put("customer_id", "C-42").then().statusCode(401);
    }

    // ---- mirror repair

    // the mirror write fails once: the Organization is already updated, the mirror is not. The same PUT again
    // leaves both equal (the Organization write is a no-op the second time)
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void aFailureWritingTheMirrorIsFixedByTheSamePutAgain() {
        create();
        Mockito.doThrow(new IllegalStateException("Keycloak unavailable"))
                .doCallRealMethod()
                .when(groups).replaceAttributes(anyString(), any(org.keycloak.representations.idm.GroupRepresentation.class), any());

        put("customer_id", "C-42").then().statusCode(500);
        assertEquals("C-42", organizationAttribute("customer_id"));
        assertEquals(null, mirrorAttribute("customer_id"));

        put("customer_id", "C-42").then().statusCode(200);
        assertEquals("C-42", mirrorAttribute("customer_id"));
    }

    // ---- helpers

    private io.restassured.response.Response put(String key, String value) {
        return put(key, value, ORG);
    }

    private io.restassured.response.Response put(String key, String value, String org) {
        return given().contentType(ContentType.JSON).body(new UpdateOrgAttributeRequest(value))
                .when().put(BASE + "/{org}/attributes/{key}", org, key);
    }

    private void create() {
        given().contentType(ContentType.JSON).body(new CreateOrgRequest(ORG, Set.of(), null, null))
                .when().post(BASE).then().statusCode(201);
    }

    private String organizationAttribute(String key) {
        OrganizationRepresentation org = testRealm.resource().organizations().search(ORG, true, 0, 10, false)
                .stream().filter(o -> ORG.equals(o.getName())).findFirst().orElseThrow();
        List<String> values = org.getAttributes() == null ? null : org.getAttributes().get(key);
        return values == null || values.isEmpty() ? null : values.getFirst();
    }

    // the mirror is written under a prefixed name (OrgAttributes.GROUP_MIRROR_PREFIX), so that it never matches a
    // native "profile" scope mapper
    private String mirrorAttribute(String key) {
        var group = testRealm.resource().getGroupByPath("/" + ORG);
        List<String> values = group.getAttributes() == null ? null : group.getAttributes().get(OrgAttributes.mirrorAttribute(key));
        return values == null || values.isEmpty() ? null : values.getFirst();
    }
}
