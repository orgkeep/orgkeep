package org.orgkeep.components.organisation.usergroup;

import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.UserGroupService;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateUserGroupRequest;
import org.orgkeep.fixtures.TestRealm;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real tokens of a named manager: the reference test of the scope mappings. The manager role is in the tokens of the
 * client of the API of Orgkeep (which the core reads), and never in those of the login client (the realm owner's
 * apps: token size, white label). Both clients get the password grant for the test, as DemoSeeder does for the login
 * client.
 * <p>
 * One realm for the whole class (@BeforeAll); the fixture is rebuilt before every test and torn down after it.
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TeamManagerTokenTest {
    private static final String ORG = "acme";
    private static final String PASSWORD = "password";
    private static final String ROLE = "team-manager:ops";

    @Inject RealmProvisioner realmProvisioner;
    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject UserGroupService userGroupService;

    @ConfigProperty(name = "quarkus.keycloak.admin-client.server-url")
    String keycloakUrl;

    private TestRealm testRealm;
    private String paulId;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
    }

    @BeforeEach
    void setUpFixture() {
        String realm = testRealm.name();
        realmProvisioner.ensureDefaults(realm);
        enablePasswordGrant(realm);
        enablePasswordGrant("orgkeep-api");
        orgService.create(realm, new CreateOrgRequest(ORG, Set.of(), null, null));
        UserRepresentation user = new UserRepresentation();
        user.setUsername("paul");
        user.setEmail("paul@acme.test");
        user.setEmailVerified(true);
        user.setFirstName("Paul");
        user.setLastName("Test");
        user.setEnabled(true);
        CredentialRepresentation credential = new CredentialRepresentation();
        credential.setType(CredentialRepresentation.PASSWORD);
        credential.setValue(PASSWORD);
        credential.setTemporary(false);
        user.setCredentials(List.of(credential));
        testRealm.createUser(user);
        paulId = memberService.add(realm, ORG, new AddMemberRequest("paul@acme.test", "Paul", "Test")).id();
        userGroupService.create(realm, ORG, new CreateUserGroupRequest("ops"));
        userGroupService.addManager(realm, ORG, "ops", paulId);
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
    void theRoleIsInTheTokenOfTheApiClientAndNotInTheTokenOfTheLoginClient() throws Exception {
        Set<String> apiRoles = orgRoles(logIn("orgkeep-api"));
        Set<String> loginRoles = orgRoles(logIn(testRealm.name()));

        assertTrue(apiRoles.contains(ROLE), apiRoles.toString());
        // the login client keeps the roles the core reads, nothing else of the org client
        assertEquals(Set.of("org-user"), loginRoles);
    }

    @Test
    void afterRemoveManagerANewTokenNoLongerHasTheRole() throws Exception {
        assertTrue(orgRoles(logIn("orgkeep-api")).contains(ROLE));

        userGroupService.removeManager(testRealm.name(), ORG, "ops", paulId);

        assertFalse(orgRoles(logIn("orgkeep-api")).contains(ROLE));
    }

    private void enablePasswordGrant(String clientId) {
        var clients = testRealm.resource().clients();
        String uuid = clients.findByClientId(clientId).get(0).getId();
        ClientRepresentation client = clients.get(uuid).toRepresentation();
        client.setDirectAccessGrantsEnabled(true);
        clients.get(uuid).update(client);
    }

    private static Set<String> orgRoles(JsonNode claims) {
        Set<String> roles = new HashSet<>();
        claims.at("/resource_access/org-" + ORG + "/roles").forEach(role -> roles.add(role.asText()));
        return roles;
    }

    private JsonNode logIn(String clientId) throws Exception {
        String form = Map.of(
                        "grant_type", "password",
                        "client_id", clientId,
                        "username", "paul",
                        "password", PASSWORD)
                .entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create(keycloakUrl + "/realms/" + testRealm.name() + "/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<String> response;
        try (HttpClient http = HttpClient.newHttpClient()) {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        }
        assertEquals(200, response.statusCode(), response.body());
        String token = new ObjectMapper().readTree(response.body()).path("access_token").asText();
        return new ObjectMapper().readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
    }
}
