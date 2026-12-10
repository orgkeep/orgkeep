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
