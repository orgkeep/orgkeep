package org.orgkeep.components.organisation;

import org.orgkeep.api.CatalogService;
import org.orgkeep.api.OrgAttributeService;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.ProductService;
import org.orgkeep.api.SeatService;
import org.orgkeep.api.exceptions.CatalogNotFoundException;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.exceptions.ProductNotFoundException;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.AssignProductRequest;
import org.orgkeep.api.model.CreateCatalogRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateProductRequest;
import org.orgkeep.api.model.QuotaCycle;
import org.orgkeep.api.model.UpdateOrgStatusRequest;
import org.orgkeep.api.model.UpdateSeatsRequest;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockMode;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.InMemoryResourceLocks;
import org.orgkeep.fixtures.TestRealm;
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
import org.mockito.Mockito;

import org.orgkeep.api.model.OrgOperationError;
import org.orgkeep.api.model.OrgOperationType;
import org.orgkeep.components.organisation.operation.PendingOperation;
import org.orgkeep.repository.keycloak.KeycloakOrgs;

import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.contains;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HTTP-level tests: the business logic is covered by OrgServiceTest,
 * here we check routing, security, status codes and exception mapping.
 * <p>
 * - @TestSecurity runs a test as a given user with given roles, without any real token.
 * - @InjectMock replaces the CurrentRealm bean by a Mockito mock for this test class,
 *   so that the whole class works in its own throwaway realm instead of the bootstrapped one.
 * <p>
 * One realm for the whole class (created once in @BeforeAll, deleted once in @AfterAll): creating and deleting a
 * realm is the most expensive part of these tests. The org this class exercises (ORG) is therefore deleted after
 * each test (@AfterEach) so every test still finds it absent at the start, as it did with a fresh realm each time.
 * Quarkus resets @InjectMock / @InjectSpy before each test regardless of the test instance lifecycle, so the
 * CurrentRealm stub is re-applied in @BeforeEach.
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OrganisationsResourceTest {
    private static final String ORG = "it-rest-org";
    // quarkus.rest.path=/api: RestAssured only knows the root path of the HTTP server, the prefix is in the URL
    private static final String BASE = "/api/admin/organisations";

    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject OrgAttributeService attributeService;
    @Inject SeatService seatService;
    @Inject KeycloakOrgs orgs;
    @Inject CatalogService catalogService;
    @Inject ProductService productService;
    // a spy on the real bean for this test class: calls go through, and a test can check that nothing was locked
    @InjectSpy InMemoryResourceLocks locks;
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

    // Deletes the orgs this class creates (ORG and, for createWithAnOwnerOfAnotherOrgReturns409WithoutNamingIt,
    // "first-org"), and every user of the realm: deleting an org only removes its client and groups, not its
    // members, and createWithAPrivilegedOwnerReturns409's "boss" is never a member of ORG (the add is refused
    // before anything is created) so it would otherwise never be cleaned up. The next test finds the realm as
    // clean as it would with a fresh realm per test.
    @AfterEach
    void cleanUp() {
        for (String org : List.of(ORG, "first-org", "other-org", "third-org")) {
            try {
                orgService.delete(testRealm.name(), org);
            } catch (OrgNotFoundException ignored) {
                // not created by this test
            }
        }
        // the orgs above are already gone, so the product is no longer assigned anywhere
        try {
            productService.delete(testRealm.name(), "it-rest-catalog", "widget");
        } catch (CatalogNotFoundException | ProductNotFoundException ignored) {
            // not created by this test
        }
        try {
            catalogService.delete(testRealm.name(), "it-rest-catalog");
        } catch (CatalogNotFoundException ignored) {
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
    void anonymousGets401() {
        given().when().get(BASE)
                .then().statusCode(401);
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-it-rest-org:org-admin")
    void orgAdminGets403() {
        given().when().get(BASE)
                .then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void createReturns201WithIds() {
        given().contentType(ContentType.JSON).body(request())
                .when().post(BASE)
                .then().statusCode(201)
                .body("id", notNullValue())
                .body("clientId", equalTo("org-" + ORG));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void createExistingReturns409() {
        create();

        given().contentType(ContentType.JSON).body(request())
                .when().post(BASE)
                .then().statusCode(409)
                .body("message", notNullValue());
    }

    // the owner of a new org follows the rules of a member: not privileged (here the realm owner themselves)
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void createWithAPrivilegedOwnerReturns409() {
        privilegedUser("boss");

        given().contentType(ContentType.JSON)
                .body(new CreateOrgRequest(ORG, Set.of(), "boss@elsewhere.test", null, "Boss", "Test"))
                .when().post(BASE)
                .then().statusCode(409)
                .body("message", equalTo("User 'boss@elsewhere.test' cannot be added to this organisation"));
        // checked before anything is created
        given().when().get(BASE + "/{org}", ORG)
                .then().statusCode(404);
    }

    // ... and no other org: same message, the other org is not named
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void createWithAnOwnerOfAnotherOrgReturns409WithoutNamingIt() {
        given().contentType(ContentType.JSON)
                .body(new CreateOrgRequest("first-org", Set.of(), "dave@elsewhere.test", null, "Dave", "Test"))
                .when().post(BASE)
                .then().statusCode(201);

        given().contentType(ContentType.JSON)
                .body(new CreateOrgRequest(ORG, Set.of(), "dave@elsewhere.test", null, "Dave", "Test"))
                .when().post(BASE)
                .then().statusCode(409)
                .body("message", equalTo("User 'dave@elsewhere.test' cannot be added to this organisation"));
    }

    // disabling an org disables its members, never a privileged one (the realm owner would lose dashboard and console)
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void setEnabledLeavesAPrivilegedMemberEnabled() {
        create();
        String paulId = memberService.add(testRealm.name(), ORG, new AddMemberRequest("paul@elsewhere.test", "Paul", "Test")).id();
        // a member who got the role afterwards: Orgkeep does not add a privileged user
        String bossId = memberService.add(testRealm.name(), ORG, new AddMemberRequest("boss@elsewhere.test", "Boss", "Test")).id();
        testRealm.createRealmRole("realm-owner");
        testRealm.grantRealmRole(bossId, "realm-owner");

        given().contentType(ContentType.JSON).body(new UpdateOrgStatusRequest(false))
                .when().put(BASE + "/{org}/enabled", ORG)
                .then().statusCode(202)
                .body("enabled", equalTo(false));
        awaitNoOperation();

        assertTrue(testRealm.resource().users().get(bossId).toRepresentation().isEnabled());
        assertFalse(testRealm.resource().users().get(paulId).toRepresentation().isEnabled());
    }

    /** An existing user holding the realm role realm-owner, as the realm owner created by the bootstrap. */
    private String privilegedUser(String username) {
        String userId = testRealm.createUser(username, username + "@elsewhere.test");
        testRealm.createRealmRole("realm-owner");
        testRealm.grantRealmRole(userId, "realm-owner");
        return userId;
    }

    // name is used in the client id and the group path: anything else than a lowercase slug is refused
    @ParameterizedTest
    @ValueSource(strings = {"", "Acme", "acme/sub", "-acme", "acme corp"})
    @TestSecurity(user = "owner", roles = "realm-owner")
    void createWithInvalidNameReturns400(String name) {
        given().contentType(ContentType.JSON).body(new CreateOrgRequest(name, Set.of(), null, null))
                .when().post(BASE)
                .then().statusCode(400);
    }

    // Same rule for a name read from the path (@Slug on the @PathParam): an org that cannot exist is refused before
    // any lock or lookup, so it never reaches a log line. Encoded here, so that it reaches the server as written:
    // %0A is a line break, %20 a space.
    @ParameterizedTest
    @ValueSource(strings = {"acme%0Afake", "Acme", "acme%20corp", "-acme"})
    @TestSecurity(user = "owner", roles = "realm-owner")
    void pathWithInvalidOrgNameReturns400(String name) {
        given().urlEncodingEnabled(false)
                .when().get(BASE + "/" + name)
                .then().statusCode(400);
        given().urlEncodingEnabled(false)
                .when().delete(BASE + "/" + name)
                .then().statusCode(400);
        Mockito.verifyNoInteractions(locks);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void createWithInvalidOwnerEmailReturns400() {
        given().contentType(ContentType.JSON).body(new CreateOrgRequest(ORG, Set.of(), "not-an-email", null, "Olivia", "Owner"))
                .when().post(BASE)
                .then().statusCode(400);
    }

    // an owner is created with a first and last name, or Keycloak asks for them at login
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void createWithOwnerWithoutNamesReturns400() {
        given().contentType(ContentType.JSON).body(new CreateOrgRequest(ORG, Set.of(), "owner@it-rest-org.test", null, "Olivia", ""))
                .when().post(BASE)
                .then().statusCode(400)
                .body("violations[0].field", containsString("ownerNamed"));
    }

    // no owner, no user created: no names needed (request() has neither)
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void createWithoutOwnerNeedsNoNames() {
        create();
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void listWithInvalidPagingReturns400() {
        given().when().get(BASE + "?max=101")
                .then().statusCode(400);
        given().when().get(BASE + "?first=-1")
                .then().statusCode(400);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void totalCountsEveryOrganisationMatchingSearch() {
        create();
        orgService.create(testRealm.name(), new CreateOrgRequest("other-org", Set.of(), null, null));

        given().when().get(BASE)
                .then().statusCode(200)
                .body("total", equalTo(2));
        given().when().get(BASE + "?search=other")
                .then().statusCode(200)
                .body("items.name", contains("other-org"))
                .body("total", equalTo(1));
    }

    // no real catalog is needed: an unknown one is enough to exercise the filtered path's total (the business logic
    // of the filter itself is covered by OrgServiceTest)
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void totalWithCatalogFilterCountsTheFilteredSet() {
        create();

        given().when().get(BASE + "?catalog=unknown")
                .then().statusCode(200)
                .body("items", empty())
                .body("total", equalTo(0));
    }

    // ---- attribute search (#40)

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void oneAttributePairFiltersOnTheValue() {
        create();
        attributeService.set(testRealm.name(), ORG, "customer_id", "C-42");
        orgService.create(testRealm.name(), new CreateOrgRequest("other-org", Set.of(), null, null));
        attributeService.set(testRealm.name(), "other-org", "customer_id", "C-420");

        given().when().get(BASE + "?attribute=customer_id:C-42")
                .then().statusCode(200)
                .body("items.name", contains(ORG))
                .body("total", equalTo(1));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void twoAttributePairsAreCombinedWithAnd() {
        create();
        attributeService.set(testRealm.name(), ORG, "customer_id", "C-42");
        attributeService.set(testRealm.name(), ORG, "contract_ref", "REF-1");
        orgService.create(testRealm.name(), new CreateOrgRequest("other-org", Set.of(), null, null));
        attributeService.set(testRealm.name(), "other-org", "customer_id", "C-42");
        attributeService.set(testRealm.name(), "other-org", "contract_ref", "REF-2");

        given().when().get(BASE + "?attribute=customer_id:C-42&attribute=contract_ref:REF-1")
                .then().statusCode(200)
                .body("items.name", contains(ORG))
                .body("total", equalTo(1));
    }

    // a value with a space or a colon: the "attribute" parameter is quoted internally against Keycloak's q=
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void aValueWithASpaceOrAColonIsFound() {
        create();
        attributeService.set(testRealm.name(), ORG, "contract_ref", "has a space");
        orgService.create(testRealm.name(), new CreateOrgRequest("other-org", Set.of(), null, null));
        attributeService.set(testRealm.name(), "other-org", "contract_ref", "acct:42");

        given().queryParam("attribute", "contract_ref:has a space").when().get(BASE)
                .then().statusCode(200)
                .body("items.name", contains(ORG));
        given().queryParam("attribute", "contract_ref:acct:42").when().get(BASE)
                .then().statusCode(200)
                .body("items.name", contains("other-org"));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void totalWithAttributeFilterIsExactEvenWithASmallPage() {
        create();
        attributeService.set(testRealm.name(), ORG, "customer_id", "C-42");
        orgService.create(testRealm.name(), new CreateOrgRequest("other-org", Set.of(), null, null));
        attributeService.set(testRealm.name(), "other-org", "customer_id", "C-42");
        orgService.create(testRealm.name(), new CreateOrgRequest("third-org", Set.of(), null, null));
        attributeService.set(testRealm.name(), "third-org", "customer_id", "C-42");

        given().when().get(BASE + "?attribute=customer_id:C-42&max=1")
                .then().statusCode(200)
                .body("items", hasSize(1))
                .body("total", equalTo(3));
    }

    // the attribute-search path (q=) must bring back the same representation as the plain path: an org found this
    // way keeps its products and its seat limits (KeycloakOrgs.search read brief representations on this path,
    // which left them empty)
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void attributeSearchKeepsProductsAndSeatLimits() {
        create();
        attributeService.set(testRealm.name(), ORG, "customer_id", "C-42");
        seatService.update(testRealm.name(), ORG, new UpdateSeatsRequest(5, null));
        catalogService.create(testRealm.name(), new CreateCatalogRequest("it-rest-catalog", "Catalog", null));
        productService.create(testRealm.name(), "it-rest-catalog", new CreateProductRequest("widget", "Widget", null));
        productService.assign(testRealm.name(), ORG, "it-rest-catalog", "widget",
                new AssignProductRequest(100L, QuotaCycle.MONTHLY));

        given().when().get(BASE + "?attribute=customer_id:C-42")
                .then().statusCode(200)
                .body("items[0].name", equalTo(ORG))
                .body("items[0].maxMembers", equalTo(5))
                .body("items[0].products", contains("it-rest-catalog/widget"));
    }

    // organisations.md claims the q= match is case-sensitive: pinned here against the real server
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void attributeSearchIsCaseSensitiveOnTheValue() {
        create();
        attributeService.set(testRealm.name(), ORG, "customer_id", "C-42");

        given().when().get(BASE + "?attribute=customer_id:c-42")
                .then().statusCode(200)
                .body("items", empty())
                .body("total", equalTo(0));
        given().when().get(BASE + "?attribute=customer_id:C-42")
                .then().statusCode(200)
                .body("items.name", contains(ORG));
    }

    // two orgs hold the same product, only one matches the attribute: exercises the in-memory intersection (and its
    // total) for real, instead of an always-empty unknown catalog
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void attributeCombinedWithProductFiltersTheAssignedSet() {
        create();
        attributeService.set(testRealm.name(), ORG, "customer_id", "C-42");
        orgService.create(testRealm.name(), new CreateOrgRequest("other-org", Set.of(), null, null));
        attributeService.set(testRealm.name(), "other-org", "customer_id", "C-99");
        catalogService.create(testRealm.name(), new CreateCatalogRequest("it-rest-catalog", "Catalog", null));
        productService.create(testRealm.name(), "it-rest-catalog", new CreateProductRequest("widget", "Widget", null));
        productService.assign(testRealm.name(), ORG, "it-rest-catalog", "widget",
                new AssignProductRequest(100L, QuotaCycle.MONTHLY));
        productService.assign(testRealm.name(), "other-org", "it-rest-catalog", "widget",
                new AssignProductRequest(100L, QuotaCycle.MONTHLY));

        given().when().get(BASE + "?catalog=it-rest-catalog&product=widget&attribute=customer_id:C-42")
                .then().statusCode(200)
                .body("items.name", contains(ORG))
                .body("total", equalTo(1));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void attributeCombinedWithSearchReturns400() {
        given().when().get(BASE + "?attribute=customer_id:C-42&search=anything")
                .then().statusCode(400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"customer_id", ":x", "customer_id:", "Customer_Id:x"})
    @TestSecurity(user = "owner", roles = "realm-owner")
    void malformedAttributeParameterReturns400(String attribute) {
        given().queryParam("attribute", attribute).when().get(BASE)
                .then().statusCode(400);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void theSameAttributeKeyTwiceReturns400() {
        given().queryParam("attribute", List.of("customer_id:C-42", "customer_id:C-43")).when().get(BASE)
                .then().statusCode(400);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void attributeCombinedWithCatalogIsAppliedInMemoryOnTheFilteredSet() {
        create();
        attributeService.set(testRealm.name(), ORG, "customer_id", "C-42");

        given().when().get(BASE + "?catalog=unknown&attribute=customer_id:C-42")
                .then().statusCode(200)
                .body("items", empty())
                .body("total", equalTo(0));
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-it-rest-org:org-admin")
    void attributeSearchByAnOrgAdminReturns403() {
        given().when().get(BASE + "?attribute=customer_id:C-42").then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void pageBeyondTheEndIsEmptyWithTheSameTotal() {
        create();

        given().when().get(BASE + "?first=50&max=10")
                .then().statusCode(200)
                .body("items", empty())
                .body("total", equalTo(1));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void listReturnsCreatedOrg() {
        create();

        given().when().get(BASE)
                .then().statusCode(200)
                .body("items.name", hasItem(ORG))
                .body("total", notNullValue());
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void getReturnsOrgDetails() {
        String id = create();

        given().when().get(BASE + "/{org}", ORG)
                .then().statusCode(200)
                .body("id", equalTo(id))
                .body("name", equalTo(ORG));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void getUnknownReturns404() {
        given().when().get(BASE + "/{org}", "unknown-org")
                .then().statusCode(404)
                .body("message", notNullValue());
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void setEnabledReturnsTheOrg() {
        create();

        given().contentType(ContentType.JSON).body(new UpdateOrgStatusRequest(false))
                .when().put(BASE + "/{org}/enabled", ORG)
                .then().statusCode(202)
                .header("Location", endsWith(BASE + "/" + ORG))
                .body("name", equalTo(ORG))
                .body("enabled", equalTo(false))
                .body("operation.type", equalTo("DISABLING"));
        awaitNoOperation();
        given().when().get(BASE + "/{org}", ORG)
                .then().statusCode(200)
                .body("enabled", equalTo(false));
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void setEnabledOnUnknownReturns404() {
        given().contentType(ContentType.JSON).body(new UpdateOrgStatusRequest(false))
                .when().put(BASE + "/{org}/enabled", "unknown-org")
                .then().statusCode(404);
    }

    // no token: refused before the service, no lock taken, no marker written
    @Test
    void setEnabledWithoutATokenReturns401AndWritesNothing() {
        orgService.create(testRealm.name(), request());

        given().contentType(ContentType.JSON).body(new UpdateOrgStatusRequest(false))
                .when().put(BASE + "/{org}/enabled", ORG)
                .then().statusCode(401);

        assertTrue(orgService.get(testRealm.name(), ORG).enabled());
        assertNull(orgService.get(testRealm.name(), ORG).operation());
    }

    // an org admin sees and starts nothing on /api/admin, whatever the org (their own included)
    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    void anOrgAdminCannotSeeOrStartAnOperation() {
        given().when().get(BASE + "/{org}", ORG).then().statusCode(403);
        given().when().get(BASE + "/{org}", "other-org").then().statusCode(403);
        given().when().get(BASE).then().statusCode(403);
        given().contentType(ContentType.JSON).body(new UpdateOrgStatusRequest(false))
                .when().put(BASE + "/{org}/enabled", "other-org")
                .then().statusCode(403);
    }

    // the marker attributes carry a "-": never an integrator attribute, never listed to an org admin
    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    void theMarkerIsNeverListedAmongTheAttributes() {
        orgService.create(testRealm.name(), request());
        var representation = orgs.getByName(testRealm.name(), ORG);
        PendingOperation.start(representation, OrgOperationType.DISABLING, 1_000);
        PendingOperation.fail(representation, OrgOperationError.KEYCLOAK_ERROR, 2_000);
        orgs.update(testRealm.name(), representation);

        given().when().get("/api/organisations/{org}/attributes", ORG)
                .then().statusCode(200)
                .body("key", org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem(
                        org.hamcrest.Matchers.startsWith("pending-operation"))));
    }

    // an org admin cannot re-enable their own org: the realm owner decides
    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    void setEnabledByAnOrgAdminReturns403() {
        given().contentType(ContentType.JSON).body(new UpdateOrgStatusRequest(true))
                .when().put(BASE + "/{org}/enabled", ORG)
                .then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void deleteReturns204ThenGetReturns404() {
        create();

        given().when().delete(BASE + "/{org}", ORG)
                .then().statusCode(204);
        given().when().get(BASE + "/{org}", ORG)
                .then().statusCode(404);
    }

    // A change in progress is simulated by holding the lock of the org on the test thread: the HTTP request is served
    // by another thread, so it finds the org busy. Disabling, deleting and creating an org of this name are refused with
    // the generic message (no org name in it)
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void changesAreRefusedWith409WhileAChangeIsInProgress() {
        create();
        try (HeldLocks held = locks.tryAcquire(LockRequest.org(testRealm.name(), ORG, LockMode.EXCLUSIVE))) {
            given().contentType(ContentType.JSON).body(new UpdateOrgStatusRequest(false))
                    .when().put(BASE + "/{org}/enabled", ORG)
                    .then().statusCode(409)
                    .body("message", equalTo("A change is in progress, try again later"));
            given().when().delete(BASE + "/{org}", ORG)
                    .then().statusCode(409)
                    .body("message", equalTo("A change is in progress, try again later"));
            // create waits up to max-wait for the lock, then answers the same 409
            given().contentType(ContentType.JSON).body(request())
                    .when().post(BASE)
                    .then().statusCode(409)
                    .body("message", equalTo("A change is in progress, try again later"));
        }
    }

    // a call refused for its role or its org never reaches the service: the lock registry (a spy) is not called at all,
    // so such a call can never block a legitimate one
    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    void forbiddenCallsTakeNoLock() {
        given().contentType(ContentType.JSON).body(new UpdateOrgStatusRequest(true))
                .when().put(BASE + "/{org}/enabled", ORG)
                .then().statusCode(403);
        given().when().delete(BASE + "/{org}", ORG)
                .then().statusCode(403);
        given().contentType(ContentType.JSON)
                .body(new AddMemberRequest("paul@elsewhere.test", "Paul", "Test"))
                .when().post("/api/organisations/{org}/members", "other-org")
                .then().statusCode(403);

        Mockito.verifyNoInteractions(locks);
    }

    // an add (a short write) of the org admin is refused with the same 409 while the org is locked, and creates no user
    @Test
    @TestSecurity(user = "alice", roles = "org-" + ORG + ":org-admin")
    void anAddIsRefusedWhileTheOrgIsLocked() {
        try (HeldLocks held = locks.tryAcquire(LockRequest.org(testRealm.name(), ORG, LockMode.EXCLUSIVE))) {
            given().contentType(ContentType.JSON)
                    .body(new AddMemberRequest("paul@elsewhere.test", "Paul", "Test"))
                    .when().post("/api/organisations/{org}/members", ORG)
                    .then().statusCode(409)
                    .body("message", equalTo("A change is in progress, try again later"));
        }
        assertTrue(testRealm.resource().users().searchByEmail("paul@elsewhere.test", true).isEmpty(),
                "no user was created for the refused add");
    }

    /** The org is deleted after each test: a job still running would make that deletion a 409. */
    private void awaitNoOperation() {
        await().atMost(2, TimeUnit.MINUTES).pollInterval(50, TimeUnit.MILLISECONDS)
                .until(() -> orgService.get(testRealm.name(), ORG).operation() == null);
    }

    private String create() {
        return given().contentType(ContentType.JSON).body(request())
                .when().post(BASE)
                .then().statusCode(201)
                .extract().path("id");
    }

    private static CreateOrgRequest request() {
        return new CreateOrgRequest(ORG, Set.of("it-rest-org.test"), null, null);
    }
}
