package org.orgkeep.components.realm.attribute;

import org.orgkeep.api.ExposedAttributeService;
import org.orgkeep.api.model.UpdateExposedAttributesRequest;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.repository.keycloak.KeycloakClientScopes;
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
import org.keycloak.representations.idm.ProtocolMapperRepresentation;
import org.mockito.Mockito;

import java.util.List;
import java.util.Set;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HTTP-level tests of /admin/exposed-attributes: backed only by the protocol mappers of the "organization" client
 * scope, checked here through the raw admin client (not through the service, the point of the test).
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ExposedAttributesResourceTest {
    private static final String BASE = "/api/admin/exposed-attributes";
    private static final String ORGANIZATION_SCOPE = "organization";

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
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void putCreatesExactlyOneMapperPerKeyWithTheExpectedConfig() {
        given().contentType(ContentType.JSON).body(new UpdateExposedAttributesRequest(List.of("customer_id", "contract_ref")))
                .when().put(BASE)
                .then().statusCode(200)
                .body("keys", containsInAnyOrder("contract_ref", "customer_id"));

        List<ProtocolMapperRepresentation> created = exposedMappers();
        assertEquals(2, created.size());
        ProtocolMapperRepresentation customerId = created.stream()
                .filter(m -> "org.customer_id".equals(m.getName())).findFirst().orElseThrow();
        assertEquals("false", customerId.getConfig().get("userinfo.token.claim"));
        assertEquals("org.customer_id", customerId.getConfig().get("claim.name"));
        // the group mirror, not the plain key (see OrgAttributes.GROUP_MIRROR_PREFIX)
        assertEquals("attr.customer_id", customerId.getConfig().get("user.attribute"));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void putWithFewerKeysDeletesTheOthers() {
        given().contentType(ContentType.JSON).body(new UpdateExposedAttributesRequest(List.of("customer_id", "contract_ref")))
                .when().put(BASE).then().statusCode(200);

        given().contentType(ContentType.JSON).body(new UpdateExposedAttributesRequest(List.of("customer_id")))
                .when().put(BASE)
                .then().statusCode(200)
                .body("keys", hasSize(1));

        assertEquals(1, exposedMappers().size());
    }

    // added by hand in the console (another claim): never listed, never deleted
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void aMapperAddedByHandIsNeverListedNorDeleted() {
        String scopeId = scopeId();
        ProtocolMapperRepresentation consoleMapper = new ProtocolMapperRepresentation();
        consoleMapper.setName("full_name");
        consoleMapper.setProtocol("openid-connect");
        consoleMapper.setProtocolMapper("oidc-usermodel-attribute-mapper");
        consoleMapper.setConfig(java.util.Map.of("user.attribute", "full_name", "claim.name", "full_name"));
        try (var response = testRealm.resource().clientScopes().get(scopeId).getProtocolMappers().createMapper(consoleMapper)) {
            // created
        }

        given().when().get(BASE).then().statusCode(200).body("keys", hasSize(0));

        given().contentType(ContentType.JSON).body(new UpdateExposedAttributesRequest(List.of()))
                .when().put(BASE).then().statusCode(200);

        assertTrue(testRealm.resource().clientScopes().get(scopeId).getProtocolMappers().getMappers().stream()
                .anyMatch(m -> "full_name".equals(m.getName())));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void moreThanTenKeysReturns409() {
        List<String> eleven = java.util.stream.IntStream.range(0, 11).mapToObj(i -> "key" + i).toList();

        given().contentType(ContentType.JSON).body(new UpdateExposedAttributesRequest(eleven))
                .when().put(BASE).then().statusCode(409);

        assertTrue(exposedMappers().isEmpty());
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void invalidKeyReturns400() {
        given().contentType(ContentType.JSON).body(new UpdateExposedAttributesRequest(List.of("Invalid-Key")))
                .when().put(BASE).then().statusCode(400);
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void orgAdminGets403() {
        given().when().get(BASE).then().statusCode(403);
    }

    @Test
    void anonymousGets401() {
        given().when().get(BASE).then().statusCode(401);
    }

    private List<ProtocolMapperRepresentation> exposedMappers() {
        return testRealm.resource().clientScopes().get(scopeId()).getProtocolMappers().getMappers().stream()
                .filter(m -> ExposedAttributeMappers.keyOf(m).isPresent())
                .toList();
    }

    private String scopeId() {
        return testRealm.resource().clientScopes().findAll().stream()
                .filter(scope -> ORGANIZATION_SCOPE.equals(scope.getName()))
                .findFirst().orElseThrow().getId();
    }
}
