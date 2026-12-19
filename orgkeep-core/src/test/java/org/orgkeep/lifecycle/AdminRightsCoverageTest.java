package org.orgkeep.lifecycle;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.keycloak.OAuth2Constants;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.KeycloakBuilder;
import org.keycloak.representations.idm.RoleRepresentation;
import org.orgkeep.api.AccountIdService;
import org.orgkeep.api.AccountSuspensionService;
import org.orgkeep.api.DashboardClient;
import org.orgkeep.api.OrgOwnerService;
import org.orgkeep.api.CatalogRoleService;
import org.orgkeep.api.CatalogService;
import org.orgkeep.api.ExposedAttributeService;
import org.orgkeep.api.LoginClientService;
import org.orgkeep.api.LoginThemeService;
import org.orgkeep.api.OrgAttributeService;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.ProductService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.ServiceAccountService;
import org.orgkeep.api.ServiceAccountSettingsService;
import org.orgkeep.api.TeamService;
import org.orgkeep.api.TokenPreviewService;
import org.orgkeep.api.TotpEnrolmentService;
import org.orgkeep.api.TwoFactorService;
import org.orgkeep.api.UserGroupService;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.AssignProductRequest;
import org.orgkeep.api.model.ConfirmTotpRequest;
import org.orgkeep.api.model.CreateCatalogRequest;
import org.orgkeep.api.model.CreateCatalogRoleRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateProductRequest;
import org.orgkeep.api.model.CreateServiceAccountRequest;
import org.orgkeep.api.model.CreateUserGroupRequest;
import org.orgkeep.api.model.GrantProductRequest;
import org.orgkeep.api.model.OrgMember;
import org.orgkeep.api.model.QuotaCycle;
import org.orgkeep.api.model.RealmManagementRoles;
import org.orgkeep.api.model.RealmRole;
import org.orgkeep.api.model.SmtpSettings;
import org.orgkeep.api.model.TotpEnrolment;
import org.orgkeep.api.model.UpdateFeatureRequest;
import org.orgkeep.api.model.UpdateLoginClientRequest;
import org.orgkeep.api.model.UpdateOrgkeepApiClientRequest;
import org.orgkeep.api.model.UpdateServiceAccountSettingsRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The production path with the least-privilege set: the realm is created by the bootstrap and the admin client is its
 * service account, which holds {@link RealmManagementRoles#GRANTED} and not realm-admin. Every area of the core is
 * used through that client: a later feature that needs a Keycloak role outside the set fails here with a 403.
 * Then what narrowing and the forbidden cases do (impersonation, for either account).
 * <p>
 * A QuarkusTestProfile restarts the application for this class (see DemoSeederTest): keep such classes few.
 */
@QuarkusTest
@TestProfile(AdminRightsCoverageTest.Profile.class)
class AdminRightsCoverageTest {
    private static final String REALM = "admin-rights";
    private static final String CLIENT_ID = "orgkeep-admin";
    private static final String SECRET = "orgkeep-admin-dev-secret";
    private static final String ORG = "acme";
    private static final String OWNER = "admin@acme.com";
    private static final String OWNER_PASSWORD = "changeme";
    private static final String KEYCLOAK_URL =
            ConfigProvider.getConfig().getValue("quarkus.keycloak.admin-client.server-url", String.class);
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();

    public static class Profile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.ofEntries(
                    Map.entry("orgkeep.realm-name", REALM),
                    Map.entry("quarkus.keycloak.devservices.realm-name", REALM),
                    Map.entry("quarkus.keycloak.admin-client.realm", REALM),
                    Map.entry("quarkus.keycloak.admin-client.grant-type", "CLIENT_CREDENTIALS"),
                    Map.entry("quarkus.keycloak.admin-client.client-id", CLIENT_ID),
                    Map.entry("quarkus.keycloak.admin-client.client-secret", SECRET),
                    Map.entry("orgkeep.keycloak.client-secret", SECRET),
                    // the realm owner logs in with the password grant below
                    Map.entry("orgkeep.owner.temporary-password", "false"),
                    Map.entry("orgkeep.dashboard.url", "http://localhost:8284"),
                    Map.entry("orgkeep.dashboard.login-theme", "orgkeep"),
                    Map.entry("orgkeep.smtp.host", "mailpit"),
                    Map.entry("orgkeep.smtp.from", "no-reply@orgkeep.test"));
        }
    }

    @Inject OnPremiseBootstrap bootstrap;
    @Inject RealmProvisioner realmService;
    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject OrgOwnerService ownerService;
    @Inject DashboardClient dashboardClient;
    @Inject CatalogService catalogService;
    @Inject CatalogRoleService catalogRoleService;
    @Inject ProductService productService;
    @Inject UserGroupService userGroupService;
    @Inject TeamService teamService;
    @Inject ServiceAccountService serviceAccountService;
    @Inject ServiceAccountSettingsService serviceAccountSettings;
    @Inject TwoFactorService twoFactorService;
    @Inject TotpEnrolmentService totpService;
    @Inject ExposedAttributeService exposedAttributes;
    @Inject OrgAttributeService orgAttributes;
    @Inject TokenPreviewService tokenPreview;
    @Inject LoginClientService loginClient;
    @Inject LoginThemeService loginTheme;
    @Inject AccountSuspensionService suspension;
    @Inject AccountIdService accountIds;
    @Inject Keycloak keycloak;

    @AfterAll
    static void deleteTheRealm() {
        try (Keycloak master = master()) {
            master.realm(REALM).remove();
        } catch (WebApplicationException ignored) {
            // the application did not start far enough to create it
        }
    }

    private static Keycloak master() {
        return KeycloakBuilder.builder().serverUrl(KEYCLOAK_URL).realm("master").clientId("admin-cli")
                .grantType(OAuth2Constants.PASSWORD).username("admin").password("admin").build();
    }

    // ---- a realm created with the set ----

    @Test
    void aNewRealmGivesBothAccountsTheGrantedRolesOnly() {
        assertEquals(Set.copyOf(RealmManagementRoles.GRANTED), serviceAccountManagementRoles());
        assertEquals(Set.copyOf(RealmManagementRoles.GRANTED), realmOwnerManagementComposites());
    }

    // ---- every area of the core, as the service account ----

    @Test
    void everyAreaOfTheCoreWorksWithTheGrantedRoles() {
        // startup again, on the existing realm: defaults, single owner, 2FA check, login security, SMTP, dashboard client
        bootstrap.onStart(null);

        // realm settings
        realmService.configureSmtp(REALM, new SmtpSettings("mailpit", 1025, "no-reply@orgkeep.test", null, null, null,
                false, false));
        serviceAccountSettings.updateRealmDefaults(REALM, new UpdateServiceAccountSettingsRequest(true));

        // catalogs and products
        catalogService.create(REALM, new CreateCatalogRequest("prod", "Production", null));
        catalogRoleService.create(REALM, "prod", new CreateCatalogRoleRequest("auditor", "Auditor", null, true));
        productService.create(REALM, "prod", new CreateProductRequest("billing", "Billing", null));
        productService.putFeature(REALM, "prod", "billing", "export", new UpdateFeatureRequest("Export"));

        // organisation, assignment, team
        String ownerId = orgService.create(REALM, new CreateOrgRequest(ORG, Set.of("acme.test"), "boss@acme.test",
                "password-long-12", "Bob", "Durand")).ownerId();
        assertNotNull(orgService.get(REALM, ORG));
        orgService.status(REALM, ORG);
        productService.assign(REALM, ORG, "prod", "billing",
                new AssignProductRequest(1000L, QuotaCycle.MONTHLY, null, null, Map.of(), Map.of()));
        userGroupService.create(REALM, ORG, new CreateUserGroupRequest("sales"));
        teamService.grantProduct(REALM, ORG, "sales", "prod", "billing", GrantProductRequest.allFeatures());

        // members
        memberService.add(REALM, ORG, new AddMemberRequest("claire@acme.test", "Claire", "Petit"));
        String memberId = memberService.list(REALM, ORG, null, null, 0, 100).items().stream()
                .filter(member -> "claire@acme.test".equals(member.email()))
                .map(OrgMember::id)
                .findFirst().orElseThrow();
        memberService.resendInvitation(REALM, ORG, memberId);
        memberService.setEnabled(REALM, ORG, memberId, false, ownerId);
        memberService.setEnabled(REALM, ORG, memberId, true, ownerId);
        memberService.lockout(REALM, ORG, memberId);
        memberService.unlock(REALM, ORG, memberId);
        suspension.suspendMember(REALM, ORG, memberId, "test", ownerId);
        suspension.liftMember(REALM, ORG, memberId);
        accountIds.setMemberAccountId(REALM, ORG, memberId, "ACC-1");
        accountIds.removeMemberAccountId(REALM, ORG, memberId);
        userGroupService.addMember(REALM, ORG, "sales", memberId);
        ownerService.grant(REALM, ORG, memberId);
        ownerService.revoke(REALM, ORG, memberId);
        assertTrue(dashboardClient.credentials().isPresent());

        // service accounts
        serviceAccountService.create(REALM, ORG, new CreateServiceAccountRequest("ci", null, null));
        serviceAccountService.regenerateSecret(REALM, ORG, "ci");
        serviceAccountService.get(REALM, ORG, "ci");
        serviceAccountService.setEnabled(REALM, ORG, "ci", false);
        serviceAccountService.setEnabled(REALM, ORG, "ci", true);
        serviceAccountSettings.update(REALM, ORG, "ci", new UpdateServiceAccountSettingsRequest(true));
        userGroupService.addServiceAccount(REALM, ORG, "sales", "ci");
        suspension.suspendServiceAccount(REALM, ORG, "ci", "test", ownerId);
        suspension.liftServiceAccount(REALM, ORG, "ci");

        // two-factor: enrolment with its confirmation, then the policies
        TotpEnrolment enrolment = totpService.start(REALM, memberId);
        totpService.confirm(REALM, memberId,
                new ConfirmTotpRequest(enrolment.secret(), totpCode(enrolment.secret()), "Phone"), ownerId);
        twoFactorService.reset(REALM, ORG, memberId, ownerId, true);
        twoFactorService.setRequired(REALM, ORG, true, ownerId, true);
        twoFactorService.setEnforced(REALM, ORG, true, ownerId);
        twoFactorService.setAllOrganisations(REALM, true, ownerId);
        twoFactorService.setAllOrganisations(REALM, false, ownerId);
        twoFactorService.setEnforced(REALM, ORG, false, ownerId);
        twoFactorService.setRequired(REALM, ORG, false, ownerId, true);

        // attributes and token preview
        orgAttributes.set(REALM, ORG, "tenant", "t-1");
        exposedAttributes.update(REALM, Set.of("tenant"));
        exposedAttributes.get(REALM);
        tokenPreview.preview(REALM, ORG, ownerId, List.of("prod"));

        // login client, orgkeep-api client, theme
        loginClient.get(REALM);
        loginClient.update(REALM, new UpdateLoginClientRequest(List.of("http://localhost:3000/*"), List.of("+"), List.of("+")));
        loginClient.updateOrgkeepApiClient(REALM,
                new UpdateOrgkeepApiClientRequest(List.of("http://localhost:3000/*"), List.of("+"), List.of("+")));
        loginTheme.setTheme(REALM, "orgkeep");

        memberService.remove(REALM, ORG, memberId);

        // end of life: disable, enable, delete
        orgService.setEnabled(REALM, ORG, false);
        awaitNoOperation();
        orgService.setEnabled(REALM, ORG, true);
        awaitNoOperation();
        productService.unassign(REALM, ORG, "prod", "billing");
        orgService.delete(REALM, ORG);
        productService.delete(REALM, "prod", "billing");
        catalogRoleService.delete(REALM, "prod", "auditor");
        catalogService.delete(REALM, "prod");
    }

    // ---- narrowing at startup, by the service account itself ----

    @Test
    void startupNarrowsARealmInTheOldFormat() {
        String management;
        String serviceAccount = serviceAccountId();
        try (Keycloak master = master()) {
            management = master.realm(REALM).clients().findByClientId(RealmManagementRoles.CLIENT_ID).get(0).getId();
            RoleRepresentation realmAdmin = master.realm(REALM).clients().get(management).roles()
                    .get(RealmManagementRoles.REALM_ADMIN).toRepresentation();
            master.realm(REALM).users().get(serviceAccount).roles().clientLevel(management).add(List.of(realmAdmin));
            master.realm(REALM).roles().get(RealmRole.REALM_OWNER.getRoleName()).addComposites(List.of(realmAdmin));
        }
        assertTrue(serviceAccountManagementRoles().contains(RealmManagementRoles.REALM_ADMIN));

        bootstrap.onStart(null);

        assertEquals(Set.copyOf(RealmManagementRoles.GRANTED), serviceAccountManagementRoles());
        assertEquals(Set.copyOf(RealmManagementRoles.GRANTED), realmOwnerManagementComposites());
    }

    @Test
    void startupNarrowsARealmWhereTheServiceAccountAlsoHoldsImpersonationDirectly() {
        String serviceAccount = serviceAccountId();
        try (Keycloak master = master()) {
            String management = master.realm(REALM).clients().findByClientId(RealmManagementRoles.CLIENT_ID).get(0).getId();
            RoleRepresentation realmAdmin = master.realm(REALM).clients().get(management).roles()
                    .get(RealmManagementRoles.REALM_ADMIN).toRepresentation();
            RoleRepresentation impersonation = master.realm(REALM).clients().get(management).roles()
                    .get("impersonation").toRepresentation();
            master.realm(REALM).users().get(serviceAccount).roles().clientLevel(management)
                    .add(List.of(realmAdmin, impersonation));
        }
        assertTrue(serviceAccountManagementRoles().contains("impersonation"));

        bootstrap.onStart(null);

        assertEquals(Set.copyOf(RealmManagementRoles.GRANTED), serviceAccountManagementRoles());
        assertEquals(Set.copyOf(RealmManagementRoles.GRANTED), realmOwnerManagementComposites());
    }

    // ---- forbidden: impersonation, for either account ----

    @Test
    void theServiceAccountCannotGiveImpersonationToItselfNorToRealmOwner() {
        String management = keycloak.realm(REALM).clients().findByClientId(RealmManagementRoles.CLIENT_ID).get(0).getId();
        RoleRepresentation impersonation = keycloak.realm(REALM).clients().get(management).roles()
                .get("impersonation").toRepresentation();

        WebApplicationException toItself = assertThrows(WebApplicationException.class, () -> keycloak.realm(REALM)
                .users().get(serviceAccountId()).roles().clientLevel(management).add(List.of(impersonation)));
        WebApplicationException toRealmOwner = assertThrows(WebApplicationException.class, () -> keycloak.realm(REALM)
                .roles().get(RealmRole.REALM_OWNER.getRoleName()).addComposites(List.of(impersonation)));

        assertEquals(403, toItself.getResponse().getStatus());
        assertEquals(403, toRealmOwner.getResponse().getStatus());
    }

    @Test
    void theRealmOwnerKeepsTheAdminApiButCannotImpersonate() throws Exception {
        String token = ownerToken();
        String ownerId = keycloak.realm(REALM).users().searchByUsername(OWNER, true).get(0).getId();

        assertEquals(200, call("GET", "/admin/realms/" + REALM + "/clients", token));
        assertEquals(403, call("POST", "/admin/realms/" + REALM + "/users/" + ownerId + "/impersonation", token));
    }

    // ---- helpers ----

    private String serviceAccountId() {
        String clientUuid = keycloak.realm(REALM).clients().findByClientId(CLIENT_ID).get(0).getId();
        return keycloak.realm(REALM).clients().get(clientUuid).getServiceAccountUser().getId();
    }

    private String managementUuid() {
        return keycloak.realm(REALM).clients().findByClientId(RealmManagementRoles.CLIENT_ID).get(0).getId();
    }

    private Set<String> serviceAccountManagementRoles() {
        return keycloak.realm(REALM).users().get(serviceAccountId()).roles().clientLevel(managementUuid()).listAll()
                .stream().map(RoleRepresentation::getName).collect(Collectors.toSet());
    }

    private Set<String> realmOwnerManagementComposites() {
        return keycloak.realm(REALM).roles().get(RealmRole.REALM_OWNER.getRoleName())
                .getClientRoleComposites(managementUuid()).stream()
                .map(RoleRepresentation::getName).collect(Collectors.toSet());
    }

    private void awaitNoOperation() {
        await().atMost(2, TimeUnit.MINUTES).pollInterval(100, TimeUnit.MILLISECONDS)
                .until(() -> orgService.get(REALM, ORG).operation() == null);
    }

    /** Password grant on the admin-cli client of the realm: its token carries no role, the admin API reads the mappings. */
    private static String ownerToken() throws Exception {
        String form = Map.of("client_id", "admin-cli", "grant_type", "password", "username", OWNER,
                        "password", OWNER_PASSWORD).entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create(KEYCLOAK_URL + "/realms/" + REALM + "/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        JsonNode body = JSON.readTree(response.body());
        return body.path("access_token").asText();
    }

    private static int call(String method, String path, String token) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(KEYCLOAK_URL + path))
                .header("Authorization", "Bearer " + token)
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    /** The 6 digit code of an authenticator app (HmacSHA1, 30 s) for the secret Keycloak returned, used as raw key. */
    private static String totpCode(String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(System.currentTimeMillis() / 1000 / 30).array());
            int offset = hash[hash.length - 1] & 0xf;
            int binary = ((hash[offset] & 0x7f) << 24) | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8) | (hash[offset + 3] & 0xff);
            return "%06d".formatted(binary % 1_000_000);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
