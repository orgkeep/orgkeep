package org.orgkeep.web.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The OpenAPI contract of the core says which response fields can be null (OpenAPI 3.1: {@code "type": ["string",
 * "null"]}), so that a client generated from it types them {@code string | null}. A @QuarkusTest because the
 * contract is built by the SmallRye OpenAPI extension from the annotations and the Bean Validation constraints:
 * only the running application shows what really comes out.
 */
@QuarkusTest
class OpenApiNullabilityTest {

    private static JsonNode schemas;

    // @BeforeEach, not @BeforeAll: the application (and the REST Assured port) is not up yet before the first test
    @BeforeEach
    void readContract() throws Exception {
        if (schemas != null) {
            return;
        }
        String json = RestAssured.get("/q/openapi?format=json").then().statusCode(200).extract().asString();
        schemas = new ObjectMapper().readTree(json).path("components").path("schemas");
    }

    @Test
    void nullableResponseFieldAcceptsNull() {
        assertTrue(types("Product", "displayName").contains("null"));
        assertTrue(types("Product", "displayName").contains("string"));
        assertTrue(types("Product", "replaces").contains("null"));
        // a number and an enum: nullable too
        assertTrue(types("OrgDetails", "maxMembers").contains("null"));
        assertTrue(types("OrgDetails", "maxMembers").contains("integer"));
        assertTrue(nullable("OrgProduct", "cycle"));
        assertTrue(nullable("OrgMember", "suspension"));
    }

    // the background operation of an organisation: absent without marker, its progress null while queued
    @Test
    void operationOfAnOrganisationIsNullable() {
        assertTrue(nullable("OrgDetails", "operation"));
        assertTrue(nullable("OrgSummary", "operation"));
        assertTrue(nullable("OrgOperation", "done"));
        assertTrue(nullable("OrgOperation", "total"));
        assertTrue(nullable("OrgOperation", "failedAt"));
        assertTrue(nullable("OrgOperation", "error"));
        assertFalse(nullable("OrgOperation", "startedAt"));
        assertTrue(nullable("OrgStatus", "operation"));
        assertFalse(nullable("OrgStatus", "enabled"));
    }

    // enabling or disabling an organisation answers 202 and no longer 200
    @Test
    void setEnabledAnswers202() throws Exception {
        String json = RestAssured.get("/q/openapi?format=json").then().statusCode(200).extract().asString();
        JsonNode responses = new ObjectMapper().readTree(json).path("paths")
                .path("/api/admin/organisations/{org}/enabled").path("put").path("responses");
        assertTrue(responses.has("202"), responses.toString());
        assertFalse(responses.has("200"), responses.toString());
    }

    @Test
    void fieldThatIsNeverNullStaysNonNullable() {
        assertEquals(List.of("string"), types("Product", "name"));
        assertEquals(List.of("boolean"), types("Product", "metered"));
        assertEquals(List.of("string"), types("OrgDetails", "id"));
    }

    @Test
    void requestKeepsItsRequiredFields() {
        List<String> required = new ArrayList<>();
        schemas.path("CreateProductRequest").path("required").forEach(n -> required.add(n.asText()));
        assertTrue(required.contains("name"), "required: " + required);
        assertFalse(required.contains("description"), "required: " + required);
    }

    @Test
    void fieldAlwaysWrittenOfARequestAndResponseRecordIsRequired() {
        assertTrue(required("Feature").contains("metered"));
        assertTrue(required("ParamDefinition").containsAll(List.of("required", "values")));
        assertTrue(required("FeatureQuota").contains("limit"));
        // still optional in the contract: it can be null
        assertFalse(required("Feature").contains("displayName"));
    }

    @Test
    void suspensionDateIsAStringOrNull() {
        assertEquals(List.of("string", "null"), types("Suspension", "suspendedAt"));
        assertEquals("date-time", schemas.path("Suspension").path("properties").path("suspendedAt").path("format").asText());
    }

    @Test
    void rawResponseEndpointsAreTypedInTheContract() {
        assertTrue(schemas.has("OrgSummary"));
        assertTrue(schemas.has("OrgSummaryPage"));
        assertTrue(schemas.has("OrgMemberPage"));
        assertTrue(schemas.has("UserGroup"));
        assertTrue(schemas.has("AvailableProduct"));
        assertTrue(schemas.has("RoleHolder"));
        assertTrue(schemas.has("ServiceAccountCredentials"));
        assertTrue(schemas.has("CreateOrgResponse"));
    }

    private static List<String> required(String schema) {
        List<String> required = new ArrayList<>();
        schemas.path(schema).path("required").forEach(n -> required.add(n.asText()));
        return required;
    }

    private static List<String> types(String schema, String property) {
        JsonNode type = schemas.path(schema).path("properties").path(property).path("type");
        List<String> types = new ArrayList<>();
        if (type.isArray()) {
            type.forEach(n -> types.add(n.asText()));
        } else if (!type.isMissingNode()) {
            types.add(type.asText());
        }
        return types;
    }

    /** For a property that is a reference (enum, record): nullable shows as an anyOf / oneOf with a null type. */
    // Every operation of the contract declares a success response, and a typed one (a schema) unless it has no body.
    // No exception today: the core has no redirect or non-JSON endpoint.
    @Test
    void everyOperationHasATypedSuccessResponse() throws Exception {
        String json = RestAssured.get("/q/openapi?format=json").then().statusCode(200).extract().asString();
        JsonNode paths = new ObjectMapper().readTree(json).path("paths");
        List<String> problems = new ArrayList<>();
        paths.properties().forEach(path -> path.getValue().properties().forEach(operation -> {
            String name = operation.getKey().toUpperCase() + " " + path.getKey();
            List<String> successCodes = new ArrayList<>();
            operation.getValue().path("responses").properties().forEach(response -> {
                if (response.getKey().startsWith("2")) {
                    successCodes.add(response.getKey());
                    boolean typed = response.getValue().path("content").properties().stream()
                            .anyMatch(media -> media.getValue().has("schema"));
                    if (!"204".equals(response.getKey()) && !typed) {
                        problems.add(name + ": " + response.getKey() + " without a schema");
                    }
                }
            });
            if (successCodes.isEmpty()) {
                problems.add(name + ": no 2xx response");
            }
        }));
        assertTrue(problems.isEmpty(), "untyped operations: " + problems);
    }

    private static boolean nullable(String schema, String property) {
        JsonNode node = schemas.path(schema).path("properties").path(property);
        if (types(schema, property).contains("null")) {
            return true;
        }
        for (String combiner : List.of("anyOf", "oneOf")) {
            for (JsonNode alternative : node.path(combiner)) {
                if ("null".equals(alternative.path("type").asText())) {
                    return true;
                }
            }
        }
        return false;
    }
}
