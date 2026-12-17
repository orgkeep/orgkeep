package org.orgkeep.components.realm.login;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import org.orgkeep.api.CatalogService;
import org.orgkeep.api.LoginClientService;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.ProductService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.TeamService;
import org.orgkeep.api.UserGroupService;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.AssignProductRequest;
import org.orgkeep.api.model.CatalogCredentials;
import org.orgkeep.api.model.CreateCatalogRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateProductRequest;
import org.orgkeep.api.model.CreateUserGroupRequest;
import org.orgkeep.api.model.Feature;
import org.orgkeep.api.model.GrantProductRequest;
import org.orgkeep.api.model.LightweightTokens;
import org.orgkeep.api.model.ParamDefinition;
import org.orgkeep.api.model.ParamType;
import org.orgkeep.api.model.QuotaCycle;
import org.orgkeep.api.model.UpdateLoginClientRequest;
import org.orgkeep.fixtures.CatalogClaims;
import org.orgkeep.fixtures.TestRealm;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.admin.client.CreatedResponseUtil;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.ClientScopeRepresentation;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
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
 * Real lightweight tokens, and their introspection by the APIs of a catalog (see "Tokens légers" in ARCHITECTURE.md).
 * Started as the spike of the lightweight mode, it checks what Keycloak really does with what Orgkeep sets up:
 * the toggle of the login client (LoginClientService), the marker, the mappers of the products kept out of the
 * lightweight token, and the credentials of the catalog client (CatalogService.regenerateSecret).
 * <p>
 * Two Keycloak rules found by the spike shape the setup:
 * <ul>
 *   <li>a client may only introspect a token whose audience it is in ("Client 'x' is not in the token audience"):
 *       the catalog client is, through "audience resolve", as soon as the token carries one of its roles;</li>
 *   <li>the introspection recomputes the claims from the scopes listed in the "scope" claim: a catalog scope must be
 *       listed there, or its claims are lost. Orgkeep creates them with include.in.token.scope=true (CatalogMapper).</li>
 * </ul>
 * Setup: the model of TeamTokenTest, reduced to one product. "shop-repository" in prod (features search and dig,
 * parameter region), assigned to acme (1000 a month, search bought); Paul is in "ops", which gives the product with a
 * quota of team of 300. A second catalog, sandbox, where acme has nothing.
 * <p>
 * One realm and one scenario for the whole class (@BeforeAll): building it (two catalogs, a product, an org, a
 * team, a member) is expensive and no test here changes it in a way another test would notice, except the lightweight
 * toggle of the login client and Paul's membership of "ops", both reset after each test (@AfterEach).
 */
@Slf4j
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LightweightTokenTest {
    private static final String ORG = "acme";
    private static final String PRODUCT = "shop-repository";
    private static final String PASSWORD = "password";
    private static final String MARKER = LightweightTokens.MARKER_CLAIM;

    @Inject RealmProvisioner realmProvisioner;
    @Inject LoginClientService loginClientService;
    @Inject CatalogService catalogService;
    @Inject ProductService productService;
    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject UserGroupService userGroupService;
    @Inject TeamService teamService;

    @ConfigProperty(name = "quarkus.keycloak.admin-client.server-url")
    String keycloakUrl;

    private final ObjectMapper json = new ObjectMapper();
    private TestRealm testRealm;
    private String paulId;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
        String realm = testRealm.name();
        realmProvisioner.ensureDefaults(realm);
        // the reason of a refused introspection is only in the events of the realm
        var events = testRealm.resource().getRealmEventsConfig();
        events.setEventsEnabled(true);
        events.setEnabledEventTypes(List.of("INTROSPECT_TOKEN_ERROR"));
        testRealm.resource().updateRealmEventsConfig(events);
        // the password grant, for the test only (as DemoSeeder does)
        enablePasswordGrant();

        catalogService.create(realm, new CreateCatalogRequest("prod", "Production", null));
        catalogService.create(realm, new CreateCatalogRequest("sandbox", "Sandbox", null));
        productService.create(realm, "prod", new CreateProductRequest(PRODUCT, "Shop repository", null,
                List.of(new Feature("search", null), new Feature("dig", null)),
                List.of(new ParamDefinition("region", ParamType.ENUM, true, "eu", List.of("eu", "us")))));
        orgService.create(realm, new CreateOrgRequest(ORG, Set.of(), null, null));
        productService.assign(realm, ORG, "prod", PRODUCT,
                new AssignProductRequest(1000L, QuotaCycle.MONTHLY, List.of("search"), Map.of()));

        paulId = member("paul");
        userGroupService.create(realm, ORG, new CreateUserGroupRequest("ops"));
        teamService.grantProduct(realm, ORG, "ops", "prod", PRODUCT, new GrantProductRequest(null, 300L, null));
        userGroupService.addMember(realm, ORG, "ops", paulId);
    }

    @AfterEach
    void resetScenario() {
        // the lightweight toggle is global to the login client: several tests turn it on and never off
        setLightweightTokens(false);
        // theIntrospectionGivesTheCurrentRights removes Paul from "ops": put him back if needed
        if (!testRealm.groupPaths(paulId).contains("/" + ORG + "/user-groups/ops")) {
            userGroupService.addMember(testRealm.name(), ORG, "ops", paulId);
        }
        // theIntrospectionOfAServiceAccountToken creates it directly, outside of Orgkeep's service accounts
        testRealm.resource().clients().findByClientId("batch")
                .forEach(client -> testRealm.resource().clients().get(client.getId()).remove());
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    // --- the lightweight token itself

    // the standard claims and the marker, nothing of the catalog: the mappers of the products are out of the
    // lightweight token. RFC 9068 expects iss, exp, aud, sub, client_id, iat, jti
    @Test
    void whatALightweightTokenCarries() throws Exception {
        String full = logIn("paul", "openid prod");
        setLightweightTokens(true);

        String token = logIn("paul", "openid prod");
        JsonNode claims = claims(token);
        log.info("Lightweight token of paul ({} bytes, full one {} bytes): {}", token.length(), full.length(),
                claims.toPrettyString());

        assertTrue(claims.path(MARKER).asBoolean(), claims.toString());
        assertTrue(claims.path("resource_access").isMissingNode(), claims.toString());
        assertTrue(claims.path("realm_access").isMissingNode(), claims.toString());
        assertTrue(CatalogClaims.of(claims, "prod").isEmpty(), claims.toString());
        assertTrue(claims.path("email").isMissingNode(), claims.toString());
        // the scope of the marker is not listed in the scope claim (white label), the catalog is
        assertEquals(Set.of("openid", "profile", "email", "prod"), scopes(claims));
        log.info("RFC 9068 claims present: {}", List.of("iss", "exp", "aud", "sub", "client_id", "iat", "jti").stream()
                .collect(Collectors.toMap(name -> name, name -> !claims.path(name).isMissingNode())));
    }

    // turned off again: full tokens, without the marker
    @Test
    void turnedOffAgain() throws Exception {
        setLightweightTokens(true);
        setLightweightTokens(false);

        JsonNode claims = claims(logIn("paul", "openid prod"));

        assertTrue(claims.path(MARKER).isMissingNode(), claims.toString());
        assertFalse(claims.at("/resource_access/prod").isMissingNode(), claims.toString());
        assertFalse(claims.at("/prod.shop-repository/quotas").isMissingNode(), claims.toString());
    }

    // --- who may introspect: the client of the catalog, for the tokens of its catalog

    // everything the full token had comes back, except the marker
    @Test
    void theCatalogIntrospectsALightweightToken() throws Exception {
        setLightweightTokens(true);
        CatalogCredentials prod = catalogService.regenerateSecret(testRealm.name(), "prod");

        JsonNode introspection = introspect(prod, logIn("paul", "openid prod"));
        log.info("Introspection of the lightweight token by prod: {}", introspection.toPrettyString());

        assertTrue(introspection.path("active").asBoolean(), introspection.toString());
        assertEquals(Set.of(PRODUCT, PRODUCT + ":search"), strings(introspection.at("/resource_access/prod/roles")));
        assertEquals(Set.of("/", "/ops"), pools(introspection.at("/prod.shop-repository/quotas")));
        assertEquals("eu", introspection.at("/prod.shop-repository/params/region").asText());
        assertFalse(introspection.at("/resource_access/org-acme").isMissingNode(), introspection.toString());
        assertTrue(introspection.path(MARKER).isMissingNode(), introspection.toString());
    }

    // before the switch, the APIs introspect full tokens: the same claims as the token itself
    @Test
    void theCatalogIntrospectsAFullToken() throws Exception {
        CatalogCredentials prod = catalogService.regenerateSecret(testRealm.name(), "prod");
        String token = logIn("paul", "openid prod");

        JsonNode introspection = introspect(prod, token);

        assertTrue(introspection.path("active").asBoolean(), introspection.toString());
        JsonNode claims = claims(token);
        assertEquals(claims.path("resource_access"), introspection.path("resource_access"));
        assertEquals(CatalogClaims.of(claims, "prod"), CatalogClaims.of(introspection, "prod"));
    }

    // a token without the catalog: its client is not in the audience, the API of the catalog gets active: false
    @Test
    void theCatalogDoesNotIntrospectATokenWithoutIt() throws Exception {
        setLightweightTokens(true);
        CatalogCredentials prod = catalogService.regenerateSecret(testRealm.name(), "prod");

        assertFalse(introspect(prod, logIn("paul", "openid")).path("active").asBoolean());
    }

    // the credentials of another catalog (another environment) do not introspect the tokens of prod
    @Test
    void anotherCatalogDoesNotIntrospect() throws Exception {
        setLightweightTokens(true);
        CatalogCredentials sandbox = catalogService.regenerateSecret(testRealm.name(), "sandbox");

        assertFalse(introspect(sandbox, logIn("paul", "openid prod")).path("active").asBoolean());
    }

    // --- what the introspection returns

    // rights changed after the token was issued: the introspection gives the current ones. Here Paul has no role of
    // prod anymore, so prod is no longer in the audience either
    @Test
    void theIntrospectionGivesTheCurrentRights() throws Exception {
        setLightweightTokens(true);
        CatalogCredentials prod = catalogService.regenerateSecret(testRealm.name(), "prod");
        String token = logIn("paul", "openid prod");
        assertTrue(introspect(prod, token).path("active").asBoolean());

        userGroupService.removeMember(testRealm.name(), ORG, "ops", paulId);

        assertFalse(introspect(prod, token).path("active").asBoolean());
    }

    // the user session ended (logout): the token is no longer active, before its exp
    @Test
    void theIntrospectionAfterLogout() throws Exception {
        setLightweightTokens(true);
        CatalogCredentials prod = catalogService.regenerateSecret(testRealm.name(), "prod");
        String token = logIn("paul", "openid prod");
        assertTrue(introspect(prod, token).path("active").asBoolean());

        testRealm.resource().users().get(paulId).logout();

        assertFalse(introspect(prod, token).path("active").asBoolean());
    }

    // a regenerated secret replaces the previous one at once
    @Test
    void theOldSecretStopsWorking() throws Exception {
        CatalogCredentials old = catalogService.regenerateSecret(testRealm.name(), "prod");
        catalogService.regenerateSecret(testRealm.name(), "prod");

        HttpResponse<String> response = post("/protocol/openid-connect/token/introspect",
                Map.of("token", logIn("paul", "openid prod")), basic(old));
        assertEquals(401, response.statusCode(), response.body());
    }

    // --- phantom token: a gateway introspects the lightweight token and passes a full JWT to the APIs behind it.
    // The introspection answers JSON, which is no bearer token. Keycloak can add the full access token, signed, as a
    // "jwt" field: the attribute "Support JWT claim in Introspection Response" on the introspecting client (set by
    // Orgkeep on every catalog client), and "Accept: application/jwt" on the request. Spike of 2026-10-29

    // only with the header; the attribute is read on the client that introspects (on the login client, the client the
    // token was issued to, it has no effect: found by the spike)
    @Test
    void theCatalogGivesTheFullJwtOnlyWithTheHeader() throws Exception {
        setLightweightTokens(true);
        CatalogCredentials prod = catalogService.regenerateSecret(testRealm.name(), "prod");

        assertTrue(introspectAsJwt(prod, logIn("paul", "openid prod")).has("jwt"));
        // without "Accept: application/jwt": the plain JSON answer
        assertFalse(introspect(prod, logIn("paul", "openid prod")).has("jwt"));
    }

    /** The introspection with "Accept: application/jwt": Keycloak adds the "jwt" field only with this header. */
    private JsonNode introspectAsJwt(CatalogCredentials credentials, String token) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(credentials.introspectionUrl()))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/jwt")
                .header("Authorization", "Basic " + basic(credentials))
                .POST(HttpRequest.BodyPublishers.ofString("token=" + URLEncoder.encode(token, StandardCharsets.UTF_8)))
                .build();
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode(), response.body());
            return json.readTree(response.body());
        }
    }

    // the jwt field is the full version of the lightweight token: same jti and exp, the content of a full token
    // (roles, claims of the catalog), no marker, signed by Keycloak. An API behind the gateway verifies it offline
    @Test
    void theJwtFieldIsTheFullToken() throws Exception {
        String full = logIn("paul", "openid prod");
        setLightweightTokens(true);
        CatalogCredentials prod = catalogService.regenerateSecret(testRealm.name(), "prod");

        String lightweight = logIn("paul", "openid prod");
        String jwt = introspectAsJwt(prod, lightweight).path("jwt").asText();
        JsonNode claims = claims(jwt);
        log.info("Full token from the introspection: {} bytes (lightweight {})", jwt.length(), lightweight.length());

        assertTrue(signatureValid(jwt), "signed with the keys of the realm");
        assertEquals(claims(lightweight).path("jti"), claims.path("jti"));
        assertEquals(claims(lightweight).path("exp"), claims.path("exp"));
        assertTrue(claims.path(MARKER).isMissingNode(), claims.toString());
        assertEquals(Set.of(PRODUCT, PRODUCT + ":search"), strings(claims.at("/resource_access/prod/roles")));
        assertEquals(claims(full).path("resource_access"), claims.path("resource_access"));
        assertEquals(CatalogClaims.of(claims(full), "prod"), CatalogClaims.of(claims, "prod"));
    }

    // RFC 9701 (the whole introspection answer as a signed JWT) is not supported: plain JSON, whatever the Accept
    @Test
    void theIntrospectionAnswerAsJwtIsNotSupported() throws Exception {
        setLightweightTokens(true);
        CatalogCredentials prod = catalogService.regenerateSecret(testRealm.name(), "prod");
        HttpRequest request = HttpRequest.newBuilder(URI.create(prod.introspectionUrl()))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/token-introspection+jwt")
                .header("Authorization", "Basic " + basic(prod))
                .POST(HttpRequest.BodyPublishers.ofString(
                        "token=" + URLEncoder.encode(logIn("paul", "openid prod"), StandardCharsets.UTF_8)))
                .build();
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals("application/json", response.headers().firstValue("Content-Type").orElse(null));
            assertTrue(json.readTree(response.body()).path("active").asBoolean(), response.body());
        }
    }

    /** The RS256 signature of the token, checked with the public keys of the realm (JWKS), as an API does offline. */
    private boolean signatureValid(String jwt) throws Exception {
        String[] parts = jwt.split("\\.");
        String kid = json.readTree(Base64.getUrlDecoder().decode(parts[0])).path("kid").asText();
        HttpResponse<String> certs;
        try (HttpClient http = HttpClient.newHttpClient()) {
            certs = http.send(HttpRequest.newBuilder(URI.create(keycloakUrl + "/realms/" + testRealm.name()
                    + "/protocol/openid-connect/certs")).build(), HttpResponse.BodyHandlers.ofString());
        }
        for (JsonNode key : json.readTree(certs.body()).path("keys")) {
            if (kid.equals(key.path("kid").asText()) && "RSA".equals(key.path("kty").asText())) {
                RSAPublicKey publicKey = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(
                        new BigInteger(1, Base64.getUrlDecoder().decode(key.path("n").asText())),
                        new BigInteger(1, Base64.getUrlDecoder().decode(key.path("e").asText()))));
                Signature signature = Signature.getInstance("SHA256withRSA");
                signature.initVerify(publicKey);
                signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
                return signature.verify(Base64.getUrlDecoder().decode(parts[2]));
            }
        }
        return false;
    }

    // --- the token preview and the service accounts

    // the "evaluate" endpoint of the token preview applies the lightweight mode of the client
    @Test
    void theEvaluateEndpointAppliesTheLightweightMode() {
        setLightweightTokens(true);

        JsonNode evaluated = json.rebuild()
                .changeDefaultPropertyInclusion(inclusion -> JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.NON_NULL))
                .disable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .build()
                .valueToTree(testRealm.resource().clients().get(loginClientUuid()).clientScopesEvaluate()
                        .generateAccessToken("openid prod", paulId, null));

        assertTrue(evaluated.path("resource_access").isMissingNode(), evaluated.toString());
        assertTrue(evaluated.path(MARKER).asBoolean(), evaluated.toString());
    }

    // a service account (client_credentials) with a role of prod: its lightweight token is introspected by prod like a
    // user's. Service accounts do not exist in Orgkeep yet: its client is set up by hand, the way Orgkeep will
    @Test
    void theIntrospectionOfAServiceAccountToken() throws Exception {
        setLightweightTokens(true);
        CatalogCredentials prod = catalogService.regenerateSecret(testRealm.name(), "prod");
        ClientRepresentation batch = new ClientRepresentation();
        batch.setClientId("batch");
        batch.setPublicClient(false);
        batch.setServiceAccountsEnabled(true);
        batch.setStandardFlowEnabled(false);
        batch.setSecret("batch-secret");
        batch.setAttributes(Map.of(LightweightTokens.CLIENT_ATTRIBUTE, "true"));
        String batchUuid;
        try (Response response = testRealm.resource().clients().create(batch)) {
            batchUuid = CreatedResponseUtil.getCreatedId(response);
        }
        var batchClient = testRealm.resource().clients().get(batchUuid);
        batchClient.addDefaultClientScope(scope(MARKER).getId());
        batchClient.addDefaultClientScope(scope("prod").getId());
        String prodUuid = testRealm.resource().clients().findByClientId("prod").get(0).getId();
        String serviceAccountId = batchClient.getServiceAccountUser().getId();
        testRealm.resource().users().get(serviceAccountId).roles().clientLevel(prodUuid)
                .add(List.of(testRealm.resource().clients().get(prodUuid).roles().get(PRODUCT).toRepresentation()));

        String token = tokenResponse(Map.of("grant_type", "client_credentials", "client_id", "batch",
                "client_secret", "batch-secret")).path("access_token").asText();
        JsonNode introspection = introspect(prod, token);

        assertTrue(claims(token).path(MARKER).asBoolean());
        assertTrue(introspection.path("active").asBoolean(), introspection.toString());
        assertEquals(Set.of(PRODUCT), strings(introspection.at("/resource_access/prod/roles")));
    }

    // --- setup helpers

    /** The toggle of the realm owner, through the service: the other settings of the login client are kept. */
    private void setLightweightTokens(boolean on) {
        loginClientService.update(testRealm.name(), new UpdateLoginClientRequest(List.of(), List.of(), List.of(), null, on));
        // every update sets the security settings back, the password grant of this test included
        enablePasswordGrant();
    }

    private void enablePasswordGrant() {
        var loginClient = testRealm.resource().clients().get(loginClientUuid());
        ClientRepresentation client = loginClient.toRepresentation();
        client.setDirectAccessGrantsEnabled(true);
        loginClient.update(client);
    }

    private ClientScopeRepresentation scope(String name) {
        return testRealm.resource().clientScopes().findAll().stream()
                .filter(scope -> scope.getName().equals(name))
                .findFirst().orElseThrow();
    }

    private String loginClientUuid() {
        return testRealm.resource().clients().findByClientId(testRealm.name()).get(0).getId();
    }

    /** See TeamTokenTest.member. */
    private String member(String username) {
        UserRepresentation user = new UserRepresentation();
        user.setUsername(username);
        user.setEmail(username + "@acme.test");
        user.setEmailVerified(true);
        user.setFirstName(username);
        user.setLastName("Test");
        user.setEnabled(true);
        CredentialRepresentation credential = new CredentialRepresentation();
        credential.setType(CredentialRepresentation.PASSWORD);
        credential.setValue(PASSWORD);
        credential.setTemporary(false);
        user.setCredentials(List.of(credential));
        testRealm.createUser(user);
        return memberService.add(testRealm.name(), ORG, new AddMemberRequest(user.getEmail(), user.getFirstName(), user.getLastName())).id();
    }

    // --- HTTP calls to Keycloak, as an application and an API would make them

    /** The raw access token of the user, by password grant on the login client. */
    private String logIn(String username, String scope) throws Exception {
        return tokenResponse(Map.of("grant_type", "password", "client_id", testRealm.name(),
                "username", username, "password", PASSWORD, "scope", scope)).path("access_token").asText();
    }

    private JsonNode tokenResponse(Map<String, String> form) throws Exception {
        HttpResponse<String> response = post("/protocol/openid-connect/token", form, null);
        assertEquals(200, response.statusCode(), response.body());
        return json.readTree(response.body());
    }

    /** RFC 7662: the API authenticates with the credentials of its catalog (HTTP Basic) and sends the token. */
    private JsonNode introspect(CatalogCredentials credentials, String token) throws Exception {
        // the URL given to the realm owner: the Keycloak of Dev Services in test
        assertEquals(keycloakUrl + "/realms/" + testRealm.name() + "/protocol/openid-connect/token/introspect",
                credentials.introspectionUrl());
        HttpResponse<String> response = post("/protocol/openid-connect/token/introspect", Map.of("token", token),
                basic(credentials));
        assertEquals(200, response.statusCode(), response.body());
        JsonNode introspection = json.readTree(response.body());
        if (!introspection.path("active").asBoolean()) {
            testRealm.resource().getEvents(List.of("INTROSPECT_TOKEN_ERROR"), credentials.clientId(), null, null, null,
                            null, 0, 1)
                    .forEach(event -> log.info("Introspection refused: {}", event.getDetails().get("reason")));
        }
        return introspection;
    }

    private static String basic(CatalogCredentials credentials) {
        return Base64.getEncoder().encodeToString((credentials.clientId() + ":" + credentials.clientSecret())
                .getBytes(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> post(String path, Map<String, String> form, String basicAuth) throws Exception {
        String body = form.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(keycloakUrl + "/realms/" + testRealm.name() + path))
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
        return json.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
    }

    private static Set<String> scopes(JsonNode claims) {
        return Set.of(claims.path("scope").asText().split(" "));
    }

    private static Set<String> strings(JsonNode node) {
        Set<String> values = new HashSet<>();
        if (node.isArray()) {
            node.forEach(element -> values.add(element.asText()));
        } else if (!node.isMissingNode()) {
            values.add(node.asText());
        }
        return values;
    }

    private static Set<String> pools(JsonNode quotas) {
        return quotas.findValues("pool").stream().map(JsonNode::asText).collect(Collectors.toSet());
    }
}
