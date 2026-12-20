package org.orgkeep.components.organisation.realign;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.mockito.InjectSpy;
import io.quarkus.test.security.TestSecurity;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.mockito.Mockito;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.components.lock.InMemoryResourceLocks;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.web.CurrentRealm;

import java.util.List;
import java.util.Set;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * HTTP-level tests of POST /admin/organisations/{org}/realign: routing, security, status codes and the shape of the
 * report. The planning is covered by RealignPlannerTest, the effect on Keycloak by RealignServiceTest.
 * <p>
 * One realm and two orgs ("acme" and "other") for the whole class; before every test the root group of acme gets a
 * realm role it should not have and its group "admin" a subgroup, so that there is always something to realign.
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OrgRealignResourceTest {
    private static final String ORG = "acme";
    // quarkus.rest.path=/api: RestAssured only knows the root path of the HTTP server, the prefix is in the URL
    private static final String URL = "/api/admin/organisations/{org}/realign";

    @Inject OrgService orgService;
    // a spy on the real bean: calls go through, and a test can check that nothing was locked
    @InjectSpy InMemoryResourceLocks locks;
    @InjectMock CurrentRealm currentRealm;

    private TestRealm testRealm;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
        orgService.create(testRealm.name(), new CreateOrgRequest(ORG, Set.of(), null, null));
        orgService.create(testRealm.name(), new CreateOrgRequest("other", Set.of(), null, null));
    }

    @BeforeEach
    void drift() {
        Mockito.when(currentRealm.name()).thenReturn(testRealm.name());
        var realm = testRealm.resource();
        if (realm.roles().list().stream().noneMatch(role -> "foreign".equals(role.getName()))) {
            RoleRepresentation foreign = new RoleRepresentation();
            foreign.setName("foreign");
            realm.roles().create(foreign);
        }
        realm.groups().group(realm.getGroupByPath("/" + ORG).getId()).roles().realmLevel()
                .add(List.of(realm.roles().get("foreign").toRepresentation()));
        GroupRepresentation interns = new GroupRepresentation();
        interns.setName("interns");
        try {
            realm.groups().group(realm.getGroupByPath("/acme/user-groups/admin").getId()).subGroup(interns).close();
        } catch (WebApplicationException alreadyThere) {
            // from a previous test
        }
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void aDryRunAnswersTheReportAndWritesNothing() {
        given().when().post(URL + "?dryRun=true", ORG)
                .then().statusCode(200)
                .body("organisation", equalTo(ORG))
                .body("applied", equalTo(false))
                .body("groups", hasSize(1))
                .body("groups[0].path", equalTo("/acme"))
                .body("groups[0].rolesGranted", empty())
                .body("groups[0].rolesRevoked", hasSize(1))
                .body("groups[0].rolesRevoked[0].client", nullValue())
                .body("groups[0].rolesRevoked[0].role", equalTo("foreign"))
                .body("groups[0].attributesWritten", empty())
                .body("groups[0].attributesRemoved", empty())
                .body("warnings", hasSize(1))
                .body("warnings[0].path", equalTo("/acme/user-groups/admin/interns"))
                .body("warnings[0].code", equalTo("SUBGROUP"))
                .body("warnings[0].role", nullValue());

        Mockito.verifyNoInteractions(locks);
        assertEquals(1, rootRealmRoles());
    }

    // dryRun absent: the realign is applied
    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void withoutDryRunTheRealignIsApplied() {
        given().when().post(URL, ORG)
                .then().statusCode(200)
                .body("applied", equalTo(true))
                .body("groups[0].path", equalTo("/acme"))
                .body("groups[0].rolesRevoked[0].role", equalTo("foreign"));

        assertEquals(0, rootRealmRoles());
        given().when().post(URL + "?dryRun=false", ORG)
                .then().statusCode(200)
                .body("applied", equalTo(true))
                .body("groups", empty());
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-owner")
    void anOrgOwnerGets403() {
        assertForbiddenAndUntouched();
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-admin")
    void anOrgAdminGets403() {
        assertForbiddenAndUntouched();
    }

    @Test
    @TestSecurity(user = "alice", roles = "org-acme:org-user")
    void anOrgUserGets403() {
        assertForbiddenAndUntouched();
    }

    @Test
    @TestSecurity(user = "mallory", roles = "org-other:org-admin")
    void theAdminOfAnotherOrgGets403() {
        assertForbiddenAndUntouched();
    }

    @Test
    void withoutATokenTheAnswerIs401AndNothingIsLocked() {
        given().when().post(URL, ORG).then().statusCode(401);

        Mockito.verifyNoInteractions(locks);
        assertEquals(1, rootRealmRoles());
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void anUnknownOrgGets404() {
        given().when().post(URL, "nobody").then().statusCode(404);
        given().when().post(URL + "?dryRun=true", "nobody").then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void anOrgWithoutItsRootGroupGets404() {
        orgService.create(testRealm.name(), new CreateOrgRequest("no-root", Set.of(), null, null));
        var realm = testRealm.resource();
        realm.groups().group(realm.getGroupByPath("/no-root").getId()).remove();

        given().when().post(URL, "no-root").then().statusCode(404);
        given().when().post(URL + "?dryRun=true", "no-root").then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "owner", roles = "realm-owner")
    void aNameThatIsNotASlugGets400() {
        given().when().post(URL, "Not_A_Slug").then().statusCode(400);
    }

    /** 403 is decided before any lock and any write: the drift is still there. */
    private void assertForbiddenAndUntouched() {
        given().when().post(URL, ORG).then().statusCode(403);
        given().when().post(URL + "?dryRun=true", ORG).then().statusCode(403);

        Mockito.verifyNoInteractions(locks);
        assertEquals(1, rootRealmRoles());
    }

    private int rootRealmRoles() {
        var realm = testRealm.resource();
        var mappings = realm.groups().group(realm.getGroupByPath("/" + ORG).getId()).roles().realmLevel().listAll();
        return mappings.size();
    }
}
