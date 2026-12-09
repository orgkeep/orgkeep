package org.orgkeep.components.catalog.product;

import org.orgkeep.api.CatalogService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.ProductService;
import org.orgkeep.api.exceptions.ResourceNotFoundException;
import org.orgkeep.api.model.AssignProductRequest;
import org.orgkeep.api.model.CreateCatalogRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateProductRequest;
import org.orgkeep.api.model.Feature;
import org.orgkeep.api.model.ParamDefinition;
import org.orgkeep.api.model.ParamType;
import org.orgkeep.api.model.QuotaCycle;
import org.orgkeep.api.model.UpdateFeatureRequest;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.web.CurrentRealm;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;

/**
 * Products and their assignment through the REST API: security, validation and status codes.
 * The behaviour in Keycloak is covered by ProductServiceTest.
 * <p>
 * The catalog and the org are created once (@BeforeAll); the products a test creates under a fixed name ("billing",
 * "repo") are unassigned and deleted after each test (@AfterEach).
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProductsResourceTest {
    private static final String PRODUCTS = "/api/admin/catalogs/{catalog}/products";
    private static final String ASSIGNMENT = "/api/admin/organisations/{org}/catalogs/{catalog}/products/{product}";
    private static final String CATALOG = "prod";
    private static final String ORG = "acme";

    @Inject CatalogService catalogService;
    @Inject OrgService orgService;
    @Inject ProductService productService;
    @InjectMock CurrentRealm currentRealm;

    private TestRealm testRealm;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
        catalogService.create(testRealm.name(), new CreateCatalogRequest(CATALOG, "Production", null));
        orgService.create(testRealm.name(), new CreateOrgRequest(ORG, Set.of(), null, null));
    }

    @BeforeEach
    void stubCurrentRealm() {
        Mockito.when(currentRealm.name()).thenReturn(testRealm.name());
    }

    @AfterEach
    void cleanUp() {
        for (String product : List.of("billing-v2", "billing", "repo")) {
            try {
                productService.unassign(testRealm.name(), ORG, CATALOG, product);
            } catch (ResourceNotFoundException ignored) {
                // not assigned by this test
            }
            try {
                productService.delete(testRealm.name(), CATALOG, product);
            } catch (ResourceNotFoundException ignored) {
                // not created by this test
            }
        }
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void orgAdminGets403() {
        given().when().get(PRODUCTS, CATALOG)
                .then().statusCode(403);
        given().contentType(ContentType.JSON).body(new AssignProductRequest(10L, QuotaCycle.DAILY))
                .when().put(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(403);
        // the rule of a quota is the realm owner's: an org admin cannot set it
        given().contentType(ContentType.JSON).body("{\"quota\": 10, \"cycle\": \"DAILY\", \"limit\": \"SOFT\"}")
                .when().put(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(403);
    }

    // an org user (no org role) is refused too
    @Test
    @TestSecurity(user = "bob", roles = "org-acme:org-user")
    void orgUserCannotSetALimit() {
        given().contentType(ContentType.JSON).body("{\"quota\": 10, \"cycle\": \"DAILY\", \"limit\": \"SOFT\"}")
                .when().put(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void createReturns201ThenGetAndList() {
        createBilling();

        given().when().get(PRODUCTS + "/{product}", CATALOG, "billing")
                .then().statusCode(200)
                .body("catalog", equalTo(CATALOG))
                .body("features.name", contains("read", "write"))
                .body("params[0].type", equalTo("ENUM"))
                .body("orgCount", equalTo(0));
        given().when().get(PRODUCTS, CATALOG)
                .then().statusCode(200)
                .body("name", contains("billing"));
        given().when().get(PRODUCTS, "unknown")
                .then().statusCode(404);
        createBillingRequest().then().statusCode(409);
    }

    // slugs only: a ":" would clash with the "<product>:<feature>" names of the features
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void invalidNamesReturn400() {
        given().contentType(ContentType.JSON).body(new CreateProductRequest("billing:read", "Billing", null))
                .when().post(PRODUCTS, CATALOG)
                .then().statusCode(400);
        given().contentType(ContentType.JSON).body(new CreateProductRequest("billing", "Billing", null,
                        List.of(new Feature("Read", null)), List.of()))
                .when().post(PRODUCTS, CATALOG)
                .then().statusCode(400);
        createBilling();
        given().contentType(ContentType.JSON).body(new UpdateFeatureRequest(null))
                .when().put(PRODUCTS + "/{product}/features/{feature}", CATALOG, "billing", "export:all")
                .then().statusCode(400);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void assignListUnassign() {
        createBilling();

        given().contentType(ContentType.JSON)
                .body(new AssignProductRequest(500L, QuotaCycle.MONTHLY, List.of("read"), Map.of("region", "us")))
                .when().put(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(200)
                .body("boughtFeatures", contains("read"))
                .body("params.region", equalTo("us"));
        given().when().get("/api/admin/organisations/{org}/products", ORG)
                .then().statusCode(200)
                .body("product", contains("billing"));
        // the assignment resources have their own, more specific paths: the organisation itself is still found
        given().when().get("/api/admin/organisations/{org}", ORG)
                .then().statusCode(200)
                .body("name", equalTo(ORG));
        given().when().get("/api/admin/organisations?catalog={catalog}&product={product}", CATALOG, "billing")
                .then().statusCode(200)
                .body("items.name", contains(ORG))
                .body("items[0].products", contains("prod/billing"))
                .body("total", equalTo(1));

        given().when().delete(PRODUCTS + "/{product}", CATALOG, "billing")
                .then().statusCode(409);
        given().when().delete(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(204);
        given().when().delete(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(404);
        given().when().delete(PRODUCTS + "/{product}", CATALOG, "billing")
                .then().statusCode(204);
    }

    // "metered" read from the JSON body; a first metered feature on an assigned product answers 409
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void meteredFeatures() {
        createBilling();
        given().contentType(ContentType.JSON).body("{\"metered\": true}")
                .when().put(PRODUCTS + "/{product}/features/{feature}", CATALOG, "billing", "search")
                .then().statusCode(200)
                .body("metered", equalTo(true))
                .body("features.find { it.name == 'search' }.metered", equalTo(true));
        given().when().delete(PRODUCTS + "/{product}/features/{feature}", CATALOG, "billing", "search")
                .then().statusCode(200)
                .body("metered", equalTo(false));

        given().contentType(ContentType.JSON).body(new AssignProductRequest(10L, QuotaCycle.DAILY))
                .when().put(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(200);
        given().contentType(ContentType.JSON).body("{\"metered\": true}")
                .when().put(PRODUCTS + "/{product}/features/{feature}", CATALOG, "billing", "search")
                .then().statusCode(409)
                .body("message", containsString("billing"));
    }

    // the JSON of an assignment of a metered product: featureQuotas keyed by feature, no quota of product
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void assignAMeteredProduct() {
        given().contentType(ContentType.JSON)
                .body("{\"name\": \"repo\", \"displayName\": \"Repository\", "
                        + "\"features\": [{\"name\": \"read\"}, {\"name\": \"search\", \"metered\": true}]}")
                .when().post(PRODUCTS, CATALOG)
                .then().statusCode(201)
                .body("metered", equalTo(true));

        given().contentType(ContentType.JSON)
                .body("{\"boughtFeatures\": [\"read\", \"search\"], "
                        + "\"featureQuotas\": {\"search\": {\"quota\": 200, \"cycle\": \"DAILY\"}}}")
                .when().put(ASSIGNMENT, ORG, CATALOG, "repo")
                .then().statusCode(200)
                .body("quota", nullValue())
                .body("featureQuotas.search.quota", equalTo(200))
                .body("featureQuotas.search.cycle", equalTo("DAILY"));

        // Bean Validation on the quotas of the features; then the rules of the service
        given().contentType(ContentType.JSON)
                .body("{\"boughtFeatures\": [\"search\"], \"featureQuotas\": {\"search\": {\"quota\": 0, \"cycle\": \"DAILY\"}}}")
                .when().put(ASSIGNMENT, ORG, CATALOG, "repo")
                .then().statusCode(400);
        given().contentType(ContentType.JSON)
                .body("{\"boughtFeatures\": [\"search\"]}")
                .when().put(ASSIGNMENT, ORG, CATALOG, "repo")
                .then().statusCode(400)
                .body("message", containsString("search"));
    }

    // the rule of the quota in the JSON, on a simple product and per feature of a metered one; the realm owner only
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void assignWithALimit() {
        createBilling();

        given().contentType(ContentType.JSON).body("{\"quota\": 10, \"cycle\": \"DAILY\", \"limit\": \"SOFT\"}")
                .when().put(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(200)
                .body("limit", equalTo("SOFT"));
        given().when().get("/api/admin/organisations/{org}/products", ORG)
                .then().statusCode(200)
                .body("limit", contains("SOFT"));
        // no rule asked: hard, never null for a quota that exists
        given().contentType(ContentType.JSON).body("{\"quota\": 10, \"cycle\": \"DAILY\"}")
                .when().put(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(200)
                .body("limit", equalTo("HARD"));

        given().contentType(ContentType.JSON)
                .body("{\"name\": \"repo\", \"displayName\": \"Repository\", "
                        + "\"features\": [{\"name\": \"search\", \"metered\": true}]}")
                .when().post(PRODUCTS, CATALOG)
                .then().statusCode(201);
        given().contentType(ContentType.JSON)
                .body("{\"boughtFeatures\": [\"search\"], "
                        + "\"featureQuotas\": {\"search\": {\"quota\": 200, \"cycle\": \"DAILY\", \"limit\": \"SOFT\"}}}")
                .when().put(ASSIGNMENT, ORG, CATALOG, "repo")
                .then().statusCode(200)
                .body("limit", nullValue())
                .body("featureQuotas.search.limit", equalTo("SOFT"));
        // the rule of a metered product goes in each feature
        given().contentType(ContentType.JSON)
                .body("{\"limit\": \"SOFT\", \"boughtFeatures\": [\"search\"], "
                        + "\"featureQuotas\": {\"search\": {\"quota\": 200, \"cycle\": \"DAILY\"}}}")
                .when().put(ASSIGNMENT, ORG, CATALOG, "repo")
                .then().statusCode(400)
                .body("message", containsString("featureQuotas"));
    }

    // an unknown value is a 400 (like an unknown cycle), not a 500
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void anUnknownLimitReturns400() {
        createBilling();

        given().contentType(ContentType.JSON).body("{\"quota\": 10, \"cycle\": \"DAILY\", \"limit\": \"MEDIUM\"}")
                .when().put(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(400);
    }

    // a feature or a product named "until" would read as the end date of the assignment in the claim of the product
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void aFeatureNamedUntilReturns400() {
        given().contentType(ContentType.JSON).body(new CreateProductRequest("billing", "Billing", null,
                        List.of(new Feature("until", null)), List.of()))
                .when().post(PRODUCTS, CATALOG)
                .then().statusCode(400)
                .body("message", containsString("until"));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void assignErrors() {
        createBilling();

        // a feature the product does not have, a value outside of the enum, no quota
        given().contentType(ContentType.JSON).body(new AssignProductRequest(10L, QuotaCycle.DAILY, List.of("export"), Map.of()))
                .when().put(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(400);
        given().contentType(ContentType.JSON).body(new AssignProductRequest(10L, QuotaCycle.DAILY, List.of(), Map.of("region", "asia")))
                .when().put(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(400);
        given().contentType(ContentType.JSON).body(Map.of("cycle", "MONTHLY"))
                .when().put(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(400);
        given().contentType(ContentType.JSON).body(new AssignProductRequest(10L, QuotaCycle.DAILY))
                .when().put(ASSIGNMENT, "unknown", CATALOG, "billing")
                .then().statusCode(404);
        given().contentType(ContentType.JSON).body(new AssignProductRequest(10L, QuotaCycle.DAILY))
                .when().put(ASSIGNMENT, ORG, CATALOG, "unknown")
                .then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void createWithReplaces() {
        createBilling();

        given().contentType(ContentType.JSON).body(v2Request("billing"))
                .when().post(PRODUCTS, CATALOG)
                .then().statusCode(201)
                .body("replaces", equalTo("billing"));
        given().when().get(PRODUCTS + "/{product}", CATALOG, "billing-v2")
                .then().statusCode(200)
                .body("replaces", equalTo("billing"));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void aBadReplacesReturns400() {
        // not a product of the catalog
        given().contentType(ContentType.JSON).body(v2Request("unknown"))
                .when().post(PRODUCTS, CATALOG)
                .then().statusCode(400)
                .body("message", containsString("unknown"));
        createBilling();
        // a feature of a product
        given().contentType(ContentType.JSON).body(v2Request("billing:read"))
                .when().post(PRODUCTS, CATALOG)
                .then().statusCode(400);
        // not a slug
        given().contentType(ContentType.JSON).body(v2Request("Billing"))
                .when().post(PRODUCTS, CATALOG)
                .then().statusCode(400);
        given().when().get(PRODUCTS + "/{product}", CATALOG, "billing-v2")
                .then().statusCode(404);
    }

    // the other 409s of these endpoints have no "code" key at all (omitted, not null)
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void otherConflictsCarryNoCode() {
        createBilling();
        given().contentType(ContentType.JSON).body("{\"metered\": true}")
                .when().put(PRODUCTS + "/{product}/features/{feature}", CATALOG, "billing", "search")
                .then().statusCode(200);
        given().contentType(ContentType.JSON).body("{\"metered\": true}")
                .when().put(PRODUCTS + "/{product}/features/{feature}", CATALOG, "billing", "dig")
                .then().statusCode(200);
        given().contentType(ContentType.JSON).body(AssignProductRequest.metered(List.of("search"),
                        Map.of("search", new org.orgkeep.api.model.FeatureQuota(10L, QuotaCycle.DAILY))))
                .when().put(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(200);

        // metered mismatch on an existing feature, metered feature bought, name taken
        given().contentType(ContentType.JSON).body("{\"metered\": false}")
                .when().put(PRODUCTS + "/{product}/features/{feature}", CATALOG, "billing", "search")
                .then().statusCode(409)
                .body("$", not(hasKey("code")));
        given().when().delete(PRODUCTS + "/{product}/features/{feature}", CATALOG, "billing", "search")
                .then().statusCode(409)
                .body("$", not(hasKey("code")));
        createBillingRequest().then().statusCode(409).body("$", not(hasKey("code")));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void theKindLockedConflictsOfAnAssignedProduct() {
        createBilling();
        given().contentType(ContentType.JSON).body(new AssignProductRequest(10L, QuotaCycle.DAILY))
                .when().put(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(200);

        // a first metered feature on an assigned simple product
        given().contentType(ContentType.JSON).body("{\"metered\": true}")
                .when().put(PRODUCTS + "/{product}/features/{feature}", CATALOG, "billing", "search")
                .then().statusCode(409)
                .body("code", equalTo("product-kind-locked"))
                .body("message", containsString("billing"));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void theLastMeteredFeatureOfAnAssignedProductIsKindLocked() {
        given().contentType(ContentType.JSON)
                .body("{\"name\": \"billing\", \"displayName\": \"Billing\", "
                        + "\"features\": [{\"name\": \"read\"}, {\"name\": \"search\", \"metered\": true}]}")
                .when().post(PRODUCTS, CATALOG)
                .then().statusCode(201);
        given().contentType(ContentType.JSON).body(AssignProductRequest.metered(List.of("read"), Map.of()))
                .when().put(ASSIGNMENT, ORG, CATALOG, "billing")
                .then().statusCode(200);

        given().when().delete(PRODUCTS + "/{product}/features/{feature}", CATALOG, "billing", "search")
                .then().statusCode(409)
                .body("code", equalTo("product-kind-locked"));
    }

    // only the realm owner creates a product, sets replaces, or assigns a v2
    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void anOrgAdminCannotCreateAV2NorAssignIt() {
        given().contentType(ContentType.JSON).body(v2Request("billing"))
                .when().post(PRODUCTS, CATALOG)
                .then().statusCode(403);
        given().contentType(ContentType.JSON).body(new AssignProductRequest(10L, QuotaCycle.DAILY))
                .when().put(ASSIGNMENT, ORG, CATALOG, "billing-v2")
                .then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "bob", roles = "org-acme:org-user")
    void aPlainUserCannotCreateAV2() {
        given().contentType(ContentType.JSON).body(v2Request("billing"))
                .when().post(PRODUCTS, CATALOG)
                .then().statusCode(403);
    }

    @Test
    void withoutATokenCreatingAV2Is401() {
        given().contentType(ContentType.JSON).body(v2Request("billing"))
                .when().post(PRODUCTS, CATALOG)
                .then().statusCode(401);
    }

    private CreateProductRequest v2Request(String replaces) {
        return new CreateProductRequest("billing-v2", "Billing v2", null, List.of(), List.of(), replaces);
    }

    private void createBilling() {
        createBillingRequest().then().statusCode(201).body("name", equalTo("billing"));
    }

    private io.restassured.response.Response createBillingRequest() {
        return given().contentType(ContentType.JSON)
                .body(new CreateProductRequest("billing", "Billing", null,
                        List.of(new Feature("read", null), new Feature("write", null)),
                        List.of(new ParamDefinition("region", ParamType.ENUM, true, "eu", List.of("eu", "us")))))
                .when().post(PRODUCTS, CATALOG);
    }
}
