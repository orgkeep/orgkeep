package org.orgkeep.components.organisation.attribute;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.orgkeep.api.AccountIdService;
import org.orgkeep.api.CatalogRoleService;
import org.orgkeep.api.CatalogService;
import org.orgkeep.api.ExposedAttributeService;
import org.orgkeep.api.LoginClientService;
import org.orgkeep.api.OrgAttributeService;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgOwnerService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.ServiceAccountService;
import org.orgkeep.api.ServiceAccountSettingsService;
import org.orgkeep.api.UserGroupService;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.UpdateLoginClientRequest;
import org.orgkeep.api.model.UpdateServiceAccountSettingsRequest;
import org.orgkeep.api.model.CatalogCredentials;
import org.orgkeep.api.model.CreateCatalogRequest;
import org.orgkeep.api.model.CreateCatalogRoleRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateRealmRequest;
import org.orgkeep.api.model.CreateServiceAccountRequest;
import org.orgkeep.api.model.CreateUserGroupRequest;
import org.orgkeep.api.model.OrgClients;
import org.orgkeep.repository.keycloak.KeycloakClients;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.CredentialRepresentation;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real tokens and real introspections (as LightweightTokenTest, ServiceAccountTokenTest): the point of this class
 * is what Keycloak really puts in a token and an introspection once "organization" is a default scope of the
 * login client and the "org.&lt;key&gt;" mappers exist, not a simulation. Introspection needs a confidential
 * client in the token's audience, which only happens when the token carries a role of that client (audience
 * resolve): a catalog role is granted directly to every subject whose introspection is checked here (owner, team
 * member, service account), the same mechanism org admins use to grant a catalog role regardless of team
 * membership (CatalogRoleService.grant).
 * <p>
 * The realm is built with RealmProvisioner.create (not the TestRealm fixture, which only reaches ensureDefaults):
 * only a realm created this way gets "organization" as a default login-client scope (decision 5 of #40, new
 * realms only).
 */
@Slf4j
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OrgAttributeTokenTest {
    private static final String PASSWORD = "password";

    @Inject RealmProvisioner realmProvisioner;
    @Inject CatalogService catalogService;
    @Inject CatalogRoleService catalogRoleService;
    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject OrgOwnerService ownerService;
    @Inject UserGroupService userGroupService;
    @Inject ServiceAccountService serviceAccountService;
    @Inject OrgAttributeService attributeService;
    @Inject ExposedAttributeService exposedAttributeService;
    @Inject AccountIdService accountIdService;
    @Inject LoginClientService loginClientService;
    @Inject ServiceAccountSettingsService serviceAccountSettingsService;
    @Inject KeycloakClients clients;
    @Inject Keycloak keycloak;

    @ConfigProperty(name = "quarkus.keycloak.admin-client.server-url")
    String keycloakUrl;

    private final ObjectMapper json = new ObjectMapper();
    private String realm;
    private String ownerId;
    private String memberId;
    private CatalogCredentials prod;

    @BeforeAll
    void setUp() {
        realm = "test-" + UUID.randomUUID().toString().substring(0, 8);
        realmProvisioner.create(new CreateRealmRequest(realm, "owner@acme.test", "s3cret"));
        enableDirectAccessGrants();

        catalogService.create(realm, new CreateCatalogRequest("prod", "Production", null));
        catalogRoleService.create(realm, "prod", new CreateCatalogRoleRequest("widget", "Widget", null, false));
        prod = catalogService.regenerateSecret(realm, "prod");

        orgService.create(realm, new CreateOrgRequest("acme", Set.of(), "owner-acme@acme.test", null, "Olivia", "Owner"));
        ownerId = keycloak.realm(realm).users().searchByEmail("owner-acme@acme.test", true).getFirst().getId();
        setPassword(ownerId);
        orgService.create(realm, new CreateOrgRequest("globex", Set.of(), null, null));

        memberId = member("acme", "paul");
        String teamMemberId = member("acme", "emma");
        userGroupService.create(realm, "acme", new CreateUserGroupRequest("ops"));
        userGroupService.addMember(realm, "acme", "ops", teamMemberId);
        member("globex", "gina");

        serviceAccountService.create(realm, "acme", new CreateServiceAccountRequest("batch", null, null));
        // "prod" has no product assigned to acme (only a catalog role, granted below): defaultCatalogs would be
        // refused (400). Added directly as a default scope, so the client credentials grant carries it without a
        // scope parameter, the same way LightweightTokenTest's service account test does it by hand
        String batchClientUuid = clients.findUuid(realm, OrgClients.serviceAccountClientId("acme", "batch")).orElseThrow();
        String prodScopeId = keycloak.realm(realm).clientScopes().findAll().stream()
                .filter(scope -> "prod".equals(scope.getName())).findFirst().orElseThrow().getId();
        clients.makeDefaultScope(realm, batchClientUuid, prodScopeId);

        attributeService.set(realm, "acme", "customer_id", "C-42");
        attributeService.set(realm, "acme", "contract_ref", "REF-1");
        exposedAttributeService.update(realm, Set.of("customer_id"));

        for (String userId : List.of(ownerId, memberId, teamMemberId, serviceAccountUserId("batch"))) {
            catalogRoleService.grant(realm, "prod", "widget", userId);
        }

        accountIdService.setMemberAccountId(realm, "acme", memberId, "ACC-1");
    }

    @AfterAll
    void tearDown() {
        try {
            keycloak.realm(realm).remove();
        } catch (WebApplicationException ignored) {
            // best effort
        }
    }

    @Test
    void ownerCreatedWithTheOrgGetsTheExposedKey() throws Exception {
        String token = logIn("owner-acme@acme.test", "openid prod");
        assertEquals("C-42", claims(token).at("/org/customer_id").asText());
        assertEquals("C-42", introspect(token).at("/org/customer_id").asText());
    }

    @Test
    void memberInUsersGetsTheExposedKey() throws Exception {
        String token = logIn("paul@acme.test", "openid prod");
        assertEquals("C-42", claims(token).at("/org/customer_id").asText());
        assertEquals("C-42", introspect(token).at("/org/customer_id").asText());
    }

    @Test
    void memberOfATeamGetsTheExposedKey() throws Exception {
        String token = logIn("emma@acme.test", "openid prod");
        assertEquals("C-42", claims(token).at("/org/customer_id").asText());
        assertEquals("C-42", introspect(token).at("/org/customer_id").asText());
    }

    @Test
    void serviceAccountGetsTheExposedKey() throws Exception {
        String clientUuid = clients.findUuid(realm, OrgClients.serviceAccountClientId("acme", "batch")).orElseThrow();
        ClientRepresentation client = keycloak.realm(realm).clients().get(clientUuid).toRepresentation();
        String token = tokenResponse(Map.of("grant_type", "client_credentials",
                "client_id", client.getClientId(), "client_secret", client.getSecret()))
                .path("access_token").asText();

        assertEquals("C-42", claims(token).at("/org/customer_id").asText());
        assertEquals("C-42", introspect(token).at("/org/customer_id").asText());
    }

    // an owner granted after the org was created must join /owners too (OrgOwnerServiceImpl.grant), not only one
    // created with it: otherwise it would never get the org's attributes (decision 4)
    @Test
    void ownerGrantedLaterGetsTheExposedKey() throws Exception {
        String laterOwnerId = member("acme", "gus");
        ownerService.grant(realm, "acme", laterOwnerId);

        String token = logIn("gus@acme.test", "openid");
        assertEquals("C-42", claims(token).at("/org/customer_id").asText());
    }

    // the ex-owner is now a plain member in users, reached the same way through the group tree
    @Test
    void anExOwnerStillGetsTheExposedKeyThroughUsers() throws Exception {
        ownerService.revoke(realm, "acme", ownerId);

        JsonNode claims = claims(logIn("owner-acme@acme.test", "openid"));
        assertEquals("C-42", claims.at("/org/customer_id").asText());
    }

    @Test
    void aNonExposedKeyIsInNoToken() throws Exception {
        JsonNode claims = claims(logIn("paul@acme.test", "openid"));
        assertTrue(claims.at("/org/contract_ref").isMissingNode(), claims.toString());
    }

    // decision "prefix the group mirror's attribute name": an integrator key named like a native "profile" scope
    // attribute (website, locale...) must not leak through that native mapper just because it is mirrored on the
    // group, even though it is never exposed by Orgkeep itself
    @Test
    void aNonExposedKeyNamedLikeANativeProfileAttributeNeverLeaksThroughIt() throws Exception {
        attributeService.set(realm, "acme", "website", "https://not-orgkeep.example");
        try {
            String token = logIn("paul@acme.test", "openid");
            JsonNode claims = claims(token);
            // positive control: "profile" is a default scope of the login client, and its native mapper did run
            // here (otherwise the absences below would prove nothing)
            assertTrue(claims.path("scope").asText().contains("profile"), claims.toString());
            assertTrue(claims.path("website").isMissingNode(), claims.toString());
            assertTrue(claims.at("/org/website").isMissingNode(), claims.toString());

            JsonNode userinfo = userinfo(token);
            assertTrue(userinfo.path("website").isMissingNode(), userinfo.toString());
        } finally {
            attributeService.remove(realm, "acme", "website");
        }
    }

    @Test
    void aMemberOfAnotherOrgGetsNoOrgClaim() throws Exception {
        JsonNode claims = claims(logIn("gina@globex.test", "openid"));
        assertTrue(claims.path("org").isMissingNode(), claims.toString());
        // but still gets its own organisation's identity
        assertEquals("[\"globex\"]", claims.path("organization").toString());
    }

    @Test
    void theRealmOwnerGetsNoOrgNorOrganizationClaim() throws Exception {
        JsonNode claims = claims(logIn("owner@acme.test", "openid"));
        assertTrue(claims.path("org").isMissingNode(), claims.toString());
        assertTrue(claims.path("organization").isMissingNode(), claims.toString());
    }

    // decision 11: neither claim is in userinfo. Paul has an exposed key and an account id (set in setUp)
    @Test
    void userinfoHasNeitherOrgNorAccountId() throws Exception {
        // the native "organization" claim was already in userinfo before #40 (unrelated to this ticket, decision
        // 11 only concerns the new claims): only "org.<key>" and "account_id" are checked here
        String token = logIn("paul@acme.test", "openid");
        JsonNode userinfo = userinfo(token);
        assertTrue(userinfo.path("org").isMissingNode(), userinfo.toString());
        assertTrue(userinfo.path("account_id").isMissingNode(), userinfo.toString());
    }

    // decision 6/7: the org's identity, the subject and the account id, when set, survive in a lightweight token;
    // the per-key attributes do not (decision 2), an API introspects for those. "sub" lets an API correlate a
    // specific account from a lightweight token alone, without introspection (spike Q5)
    @Test
    void lightweightTokenCarriesSubjectOrganizationAndAccountIdNotOrg() throws Exception {
        setLightweightTokens(true);
        try {
            String token = logIn("paul@acme.test", "openid prod");
            JsonNode claims = claims(token);
            log.info("Lightweight token of paul with organization and account_id ({} bytes): {}",
                    token.length(), claims.toPrettyString());
            assertTrue(claims.path("lightweight").asBoolean(), claims.toString());
            assertEquals(memberId, claims.path("sub").asText());
            assertEquals("[\"acme\"]", claims.path("organization").toString());
            assertEquals("ACC-1", claims.path("account_id").asText());
            assertTrue(claims.path("org").isMissingNode(), claims.toString());

            JsonNode introspection = introspect(token);
            assertEquals("ACC-1", introspection.path("account_id").asText());
            assertEquals("C-42", introspection.at("/org/customer_id").asText());
        } finally {
            setLightweightTokens(false);
        }
    }

    // a service account's lightweight token carries "sub", "organization" and "account_id" the same way (its own
    // lightweight toggle, not the login client's: ServiceAccountSettingsService)
    @Test
    void lightweightServiceAccountTokenCarriesSubjectOrganizationAndAccountIdNotOrg() throws Exception {
        accountIdService.setServiceAccountAccountId(realm, "acme", "batch", "ACC-SA");
        serviceAccountSettingsService.update(realm, "acme", "batch", new UpdateServiceAccountSettingsRequest(true));
        try {
            String clientUuid = clients.findUuid(realm, OrgClients.serviceAccountClientId("acme", "batch")).orElseThrow();
            ClientRepresentation client = keycloak.realm(realm).clients().get(clientUuid).toRepresentation();
            String token = tokenResponse(Map.of("grant_type", "client_credentials",
                    "client_id", client.getClientId(), "client_secret", client.getSecret()))
                    .path("access_token").asText();

            JsonNode claims = claims(token);
            assertTrue(claims.path("lightweight").asBoolean(), claims.toString());
            assertEquals(serviceAccountUserId("batch"), claims.path("sub").asText());
            assertEquals("[\"acme\"]", claims.path("organization").toString());
            assertEquals("ACC-SA", claims.path("account_id").asText());
            assertTrue(claims.path("org").isMissingNode(), claims.toString());
        } finally {
            serviceAccountSettingsService.update(realm, "acme", "batch", new UpdateServiceAccountSettingsRequest(false));
            accountIdService.removeServiceAccountAccountId(realm, "acme", "batch");
        }
    }

    private void setLightweightTokens(boolean on) {
        loginClientService.update(realm, new UpdateLoginClientRequest(List.of(), List.of(), List.of(), null, on));
        // every update sets the security settings back, the password grant of this test included
        enableDirectAccessGrants();
    }

    // headless password grant succeeding at once is the proxy used here for "no extra login page" (spike Q4,
    // measured on the authorization code flow): a member, a member of another org and the realm owner all log in
    // in one request, without any additional required action or challenge
    @Test
    void loginSucceedsWithoutAnExtraStep() throws Exception {
        for (String username : List.of("paul@acme.test", "gina@globex.test", "owner@acme.test")) {
            assertNotNull(logIn(username, "openid"));
        }
    }

    // ---- setup helpers

    private void enableDirectAccessGrants() {
        String uuid = keycloak.realm(realm).clients().findByClientId(realm).get(0).getId();
        ClientRepresentation client = keycloak.realm(realm).clients().get(uuid).toRepresentation();
        client.setDirectAccessGrantsEnabled(true);
        keycloak.realm(realm).clients().get(uuid).update(client);
    }

    private String serviceAccountUserId(String name) {
        String clientUuid = clients.findUuid(realm, OrgClients.serviceAccountClientId("acme", name)).orElseThrow();
        return clients.serviceAccountUser(realm, clientUuid).orElseThrow().getId();
    }

    /** A member with a password, created with memberService.add (whose username is the email). */
    private String member(String orgName, String username) {
        String id = memberService.add(realm, orgName,
                new AddMemberRequest(username + "@" + orgName + ".test", username, "Test")).id();
        setPassword(id);
        return id;
    }

    /**
     * A permanent password, given directly to a user created without one: the invitation's UPDATE_PASSWORD
     * required action is cleared too, as following the invitation link or "forgot password" would clear it.
     */
    private void setPassword(String userId) {
        CredentialRepresentation credential = new CredentialRepresentation();
        credential.setType(CredentialRepresentation.PASSWORD);
        credential.setValue(PASSWORD);
        credential.setTemporary(false);
        keycloak.realm(realm).users().get(userId).resetPassword(credential);
        var user = keycloak.realm(realm).users().get(userId).toRepresentation();
        user.setRequiredActions(List.of());
        keycloak.realm(realm).users().get(userId).update(user);
    }

    // ---- HTTP calls to Keycloak, as an application and an API would make them

    private String logIn(String username, String scope) throws Exception {
        return tokenResponse(Map.of("grant_type", "password", "client_id", realm,
                "username", username, "password", "owner@acme.test".equals(username) ? "s3cret" : PASSWORD,
                "scope", scope)).path("access_token").asText();
    }

    private JsonNode tokenResponse(Map<String, String> form) throws Exception {
        HttpResponse<String> response = post("/protocol/openid-connect/token", form, null);
        assertEquals(200, response.statusCode(), response.body());
        return json.readTree(response.body());
    }

    private JsonNode introspect(String token) throws Exception {
        HttpResponse<String> response = post("/protocol/openid-connect/token/introspect", Map.of("token", token),
                basic(prod.clientId(), prod.clientSecret()));
        assertEquals(200, response.statusCode(), response.body());
        JsonNode introspection = json.readTree(response.body());
        assertTrue(introspection.path("active").asBoolean(), introspection.toString());
        return introspection;
    }

    private JsonNode userinfo(String token) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(keycloakUrl + "/realms/" + realm + "/protocol/openid-connect/userinfo"))
                .header("Authorization", "Bearer " + token)
                .GET().build();
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode(), response.body());
            return json.readTree(response.body());
        }
    }

    private static String basic(String clientId, String clientSecret) {
        return Base64.getEncoder().encodeToString((clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> post(String path, Map<String, String> form, String basicAuth) throws Exception {
        String body = form.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(keycloakUrl + "/realms/" + realm + path))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (basicAuth != null) {
            request.header("Authorization", "Basic " + basicAuth);
        }
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    /** header.payload.signature: the payload is base64url encoded JSON. */
    private JsonNode claims(String token) throws Exception {
        assertNotNull(token);
        return json.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
    }
}
