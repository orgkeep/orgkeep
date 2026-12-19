package org.orgkeep.lifecycle;

import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.model.CreateRealmRequest;
import org.orgkeep.api.model.DashboardClientSettings;
import org.orgkeep.api.model.LoginSecuritySettings;
import org.orgkeep.api.model.SmtpSettings;
import org.orgkeep.components.realm.AdminClient;
import org.orgkeep.components.realm.BootstrapCredentials;
import org.orgkeep.components.realm.RealmBootstrap;
import org.orgkeep.components.realm.loginsecurity.ConfiguredLoginSecurity;
import org.orgkeep.config.OrgkeepConfig;
import org.orgkeep.repository.keycloak.KeycloakAdminAccess;
import org.orgkeep.repository.keycloak.KeycloakAdminAccess.Probe;
import org.orgkeep.repository.keycloak.KeycloakUnreachableException;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The startup sequence with every collaborator mocked: each test checks what is called and what is not. No Quarkus,
 * no Keycloak: the sequence is plain Java, and the real Keycloak is covered by RealmBootstrapTest and
 * ServiceAccountPathTest.
 */
class OnPremiseBootstrapTest {
    private static final BootstrapCredentials MASTER = new BootstrapCredentials("admin", "admin");
    private static final LoginSecuritySettings EMPTY_LOGIN_SECURITY =
            new LoginSecuritySettings(null, null, null, null, null, null, null);

    private final OrgkeepConfig config = mock(OrgkeepConfig.class);
    private final OrgkeepConfig.Owner owner = mock(OrgkeepConfig.Owner.class);
    private final OrgkeepConfig.Keycloak keycloak = mock(OrgkeepConfig.Keycloak.class);
    private final OrgkeepConfig.Dashboard dashboard = mock(OrgkeepConfig.Dashboard.class);
    private final OrgkeepConfig.Smtp smtp = mock(OrgkeepConfig.Smtp.class);
    private final RealmProvisioner realmService = mock(RealmProvisioner.class);
    private final RealmBootstrap realmBootstrap = mock(RealmBootstrap.class);
    private final KeycloakAdminAccess adminAccess = mock(KeycloakAdminAccess.class);
    private final BootstrapCredentialsSource credentialsSource = mock(BootstrapCredentialsSource.class);
    private final ConfiguredLoginSecurity configuredLoginSecurity = mock(ConfiguredLoginSecurity.class);
    private final RealmOwnerTwoFactorCheck twoFactorCheck = mock(RealmOwnerTwoFactorCheck.class);
    private final Sleeper sleeper = mock(Sleeper.class);

    private final OnPremiseBootstrap bootstrap = new OnPremiseBootstrap(config, realmService, realmBootstrap, adminAccess,
            credentialsSource, configuredLoginSecurity, twoFactorCheck);

    @BeforeEach
    void setUp() {
        when(config.mode()).thenReturn(OrgkeepConfig.Mode.ON_PREM);
        when(config.realmName()).thenReturn(Optional.of("acme"));
        when(config.owner()).thenReturn(owner);
        when(owner.email()).thenReturn(Optional.of("owner@acme.test"));
        when(owner.password()).thenReturn(Optional.of("changeme"));
        when(owner.firstName()).thenReturn(Optional.of("Alice"));
        when(owner.lastName()).thenReturn(Optional.of("Admin"));
        when(owner.username()).thenReturn(Optional.empty());
        when(owner.temporaryPassword()).thenReturn(true);
        when(config.keycloak()).thenReturn(keycloak);
        when(keycloak.clientId()).thenReturn("orgkeep-admin");
        when(keycloak.clientSecret()).thenReturn(Optional.of("the-secret"));
        when(config.smtp()).thenReturn(smtp);
        when(smtp.host()).thenReturn(Optional.empty());
        when(smtp.from()).thenReturn(Optional.empty());
        when(smtp.port()).thenReturn(25);
        when(smtp.fromDisplayName()).thenReturn(Optional.empty());
        when(smtp.username()).thenReturn(Optional.empty());
        when(smtp.password()).thenReturn(Optional.empty());
        when(config.dashboard()).thenReturn(dashboard);
        when(dashboard.loginTheme()).thenReturn(Optional.empty());
        when(dashboard.url()).thenReturn(Optional.empty());
        when(adminAccess.serverUrl()).thenReturn("http://keycloak:8080");
        when(credentialsSource.read()).thenReturn(Optional.empty());
        // no login security configured: the owner password check and configureLoginSecurity are no-ops by default
        when(configuredLoginSecurity.configured()).thenReturn(EMPTY_LOGIN_SECURITY);
        when(configuredLoginSecurity.effectiveMinLength()).thenReturn(0);
        // the real rule, kept behind the mock's own effectiveMinLength() stub (see the tests that override it)
        when(configuredLoginSecurity.ownerPasswordRefused(any(), any(), any())).thenCallRealMethod();

        // a clock that never reaches the deadline, so the retry tests below do not need to simulate 2 minutes
        // passing: only the "gives up" test replaces it with one that fast-forwards past it
        bootstrap.clock = () -> Instant.EPOCH;
        bootstrap.sleeper = sleeper;
    }

    @Test
    void existingRealmWithoutBootstrapCredentialsOnlyChecksDefaults() {
        when(adminAccess.probe()).thenReturn(Probe.OK);
        when(realmService.exists("acme")).thenReturn(true);

        bootstrap.onStart(null);

        verify(realmService).ensureDefaults("acme");
        verify(realmService).enforceAdminRights("acme", "orgkeep-admin");
        verifyNoInteractions(realmBootstrap);
    }

    @Test
    void existingRealmWithBootstrapCredentialsNeverUsesThem() {
        when(credentialsSource.read()).thenReturn(Optional.of(MASTER));
        when(adminAccess.probe()).thenReturn(Probe.OK);
        when(realmService.exists("acme")).thenReturn(true);

        bootstrap.onStart(null);

        // the WARN itself is only a log line: what matters is that master is not used
        verifyNoInteractions(realmBootstrap);
        verify(realmService).ensureDefaults("acme");
    }

    @Test
    void missingRealmIsCreatedWithTheBootstrapCredentials() {
        when(credentialsSource.read()).thenReturn(Optional.of(MASTER));
        when(adminAccess.probe()).thenReturn(Probe.REALM_NOT_FOUND, Probe.OK);

        bootstrap.onStart(null);

        verify(realmBootstrap).createWithBootstrapAdmin(any(CreateRealmRequest.class),
                eq(new AdminClient("orgkeep-admin", "the-secret")), eq(MASTER));
        verify(adminAccess, org.mockito.Mockito.times(2)).probe();
        // the rest of the startup goes on
        verify(realmService).enforceAdminRights("acme", "orgkeep-admin");
        verify(realmService, never()).ensureDefaults("acme");
    }

    @Test
    void missingRealmWithoutBootstrapCredentialsFailsWithAMessageThatTellsWhatToDo() throws InterruptedException {
        when(adminAccess.probe()).thenReturn(Probe.REALM_NOT_FOUND);

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> bootstrap.onStart(null));

        assertTrue(e.getMessage().contains("Realm 'acme' not found at http://keycloak:8080"), e.getMessage());
        assertTrue(e.getMessage().contains("KEYCLOAK_ADMIN_USER and KEYCLOAK_ADMIN_PASSWORD"), e.getMessage());
        verifyNoInteractions(realmBootstrap);
        verify(realmService, never()).enforceAdminRights("acme", "orgkeep-admin");
        verify(sleeper, never()).sleep(any());
    }

    @Test
    void refusedClientFailsAndCallsNothingElse() throws InterruptedException {
        when(credentialsSource.read()).thenReturn(Optional.of(MASTER));
        when(adminAccess.probe()).thenReturn(Probe.UNAUTHORIZED);

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> bootstrap.onStart(null));

        assertTrue(e.getMessage().contains("Keycloak refused the client 'orgkeep-admin' of realm 'acme'"), e.getMessage());
        assertTrue(!e.getMessage().contains("the-secret"), "no secret in the message");
        verifyNoInteractions(realmBootstrap, realmService);
        verify(sleeper, never()).sleep(any());
    }

    // ---- Startup retry of the first probe (#37) ----

    @Test
    void unreachableProbeIsRetriedThenSucceeds() throws InterruptedException {
        when(adminAccess.probe())
                .thenThrow(new KeycloakUnreachableException("unreachable", new RuntimeException("connection refused")))
                .thenThrow(new KeycloakUnreachableException("unreachable", new RuntimeException("connection refused")))
                .thenReturn(Probe.OK);
        when(realmService.exists("acme")).thenReturn(true);

        bootstrap.onStart(null);

        verify(realmService).ensureDefaults("acme");
        verify(realmService).enforceAdminRights("acme", "orgkeep-admin");
        verify(sleeper, atLeast(2)).sleep(any());
        verifyNoInteractions(realmBootstrap);
    }

    @Test
    void unreachableProbeGivesUpAfterTheDeadline() {
        // every call to the clock jumps well past the retry window: the loop gives up on the first retry
        AtomicReference<Instant> time = new AtomicReference<>(Instant.EPOCH);
        bootstrap.clock = () -> time.getAndUpdate(t -> t.plus(Duration.ofMinutes(5)));
        KeycloakUnreachableException unreachable = new KeycloakUnreachableException(
                "Cannot get a token from Keycloak at http://keycloak:8080", new RuntimeException("connection refused"));
        when(adminAccess.probe()).thenThrow(unreachable);

        KeycloakUnreachableException e = assertThrows(KeycloakUnreachableException.class, () -> bootstrap.onStart(null));

        assertTrue(e.getMessage().contains("Cannot get a token from Keycloak"), e.getMessage());
        assertTrue(e.getMessage().contains("gave up after retrying"), e.getMessage());
        verifyNoInteractions(realmBootstrap, realmService);
    }

    @Test
    void unreachableOnTheSafetyNetProbeIsNotRetried() throws InterruptedException {
        when(credentialsSource.read()).thenReturn(Optional.of(MASTER));
        when(adminAccess.probe())
                .thenReturn(Probe.REALM_NOT_FOUND)
                .thenThrow(new KeycloakUnreachableException("second probe failed", new RuntimeException("boom")));

        assertThrows(KeycloakUnreachableException.class, () -> bootstrap.onStart(null));

        verify(realmBootstrap).createWithBootstrapAdmin(any(CreateRealmRequest.class),
                eq(new AdminClient("orgkeep-admin", "the-secret")), eq(MASTER));
        verify(sleeper, never()).sleep(any());
    }

    // the runtime client is an admin of master (tests): the token works, only the realm is missing
    @Test
    void realmAbsentWhileTheTokenWorksIsCreatedToo() {
        when(credentialsSource.read()).thenReturn(Optional.of(MASTER));
        when(adminAccess.probe()).thenReturn(Probe.OK);
        when(realmService.exists("acme")).thenReturn(false);

        bootstrap.onStart(null);

        verify(realmBootstrap).createWithBootstrapAdmin(any(CreateRealmRequest.class),
                eq(new AdminClient("orgkeep-admin", "the-secret")), eq(MASTER));
        verify(adminAccess, org.mockito.Mockito.times(1)).probe();
    }

    @Test
    void forbiddenOnTheFirstAdminCallTellsWhichRightsAreMissing() {
        when(adminAccess.probe()).thenReturn(Probe.OK);
        when(realmService.exists("acme")).thenReturn(true);
        Response forbidden = mock(Response.class);
        when(forbidden.getStatus()).thenReturn(403);
        WebApplicationException refusal = mock(WebApplicationException.class);
        when(refusal.getResponse()).thenReturn(forbidden);
        org.mockito.Mockito.doThrow(refusal).when(realmService).ensureDefaults("acme");

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> bootstrap.onStart(null));

        assertTrue(e.getMessage().contains("lacks rights on the admin API"), e.getMessage());
        assertTrue(e.getMessage().contains("manage-realm") && e.getMessage().contains("query-organizations"), e.getMessage());
        assertTrue(e.getMessage().contains("Full scope allowed"), e.getMessage());
    }

    // a 401 in the middle of the sequence (the secret changed since the probe, say): the same message as a refused probe
    @Test
    void unauthorizedMidSequenceIsReportedAsARefusedClient() {
        when(adminAccess.probe()).thenReturn(Probe.OK);
        when(realmService.exists("acme")).thenReturn(true);
        Response unauthorized = mock(Response.class);
        when(unauthorized.getStatus()).thenReturn(401);
        WebApplicationException refusal = mock(WebApplicationException.class);
        when(refusal.getResponse()).thenReturn(unauthorized);
        org.mockito.Mockito.doThrow(refusal).when(realmService).enforceAdminRights("acme", "orgkeep-admin");

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> bootstrap.onStart(null));

        assertTrue(e.getMessage().contains("Keycloak refused the client 'orgkeep-admin' of realm 'acme'"), e.getMessage());
    }

    @Test
    void missingClientSecretFailsBeforeAnyCall() {
        when(keycloak.clientSecret()).thenReturn(Optional.empty());

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> bootstrap.onStart(null));

        assertEquals("orgkeep.keycloak.client-secret (ORGKEEP_KEYCLOAK_CLIENT_SECRET) is required in ON_PREM mode",
                e.getMessage());
        verifyNoInteractions(adminAccess, realmService, realmBootstrap);
    }

    @Test
    void saasModeDoesNothing() {
        when(config.mode()).thenReturn(OrgkeepConfig.Mode.SAAS);

        bootstrap.onStart(null);

        verifyNoInteractions(adminAccess, realmService, realmBootstrap);
    }

    // ---- Realm owner from the configuration ----

    @Test
    void existingRealmEnforcesTheOwnerByEmailWithoutAPassword() {
        existingRealm();
        when(owner.password()).thenReturn(Optional.empty());

        bootstrap.onStart(null);

        verify(realmService).enforceSingleOwner("acme", Optional.empty(), "owner@acme.test");
    }

    @Test
    void existingRealmEnforcesTheOwnerByUsernameWhenSet() {
        existingRealm();
        when(owner.username()).thenReturn(Optional.of("alice"));

        bootstrap.onStart(null);

        verify(realmService).enforceSingleOwner("acme", Optional.of("alice"), "owner@acme.test");
        verify(twoFactorCheck).check("acme", Optional.of("alice"), "owner@acme.test");
    }

    @Test
    void newRealmWithoutAPasswordFailsAndEnforcesNothing() {
        when(credentialsSource.read()).thenReturn(Optional.of(MASTER));
        when(adminAccess.probe()).thenReturn(Probe.REALM_NOT_FOUND);
        when(owner.password()).thenReturn(Optional.empty());

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> bootstrap.onStart(null));

        assertEquals("orgkeep.owner.password (ORGKEEP_OWNER_PASSWORD) is required in ON_PREM mode", e.getMessage());
        verifyNoInteractions(realmBootstrap);
        verify(realmService, never()).enforceSingleOwner(any(), any(), any());
    }

    @Test
    void newRealmDoesNotEnforceTheOwner() {
        when(credentialsSource.read()).thenReturn(Optional.of(MASTER));
        when(adminAccess.probe()).thenReturn(Probe.REALM_NOT_FOUND, Probe.OK);

        bootstrap.onStart(null);

        verify(realmService, never()).enforceSingleOwner(any(), any(), any());
    }

    @Test
    void aFailureOfTheOwnerCheckFailsTheStartup() {
        existingRealm();
        doThrow(new IllegalStateException("owner not found"))
                .when(realmService).enforceSingleOwner(any(), any(), any());

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> bootstrap.onStart(null));

        assertEquals("owner not found", e.getMessage());
    }

    // ---- SMTP ----

    @Test
    void withoutSmtpHostTheRealmSmtpIsLeftAlone() {
        existingRealm();

        bootstrap.onStart(null);

        verify(realmService, never()).configureSmtp(any(), any());
    }

    @Test
    void aBlankSmtpHostIsTreatedAsNoHost() {
        existingRealm();
        when(smtp.host()).thenReturn(Optional.of(" "));

        bootstrap.onStart(null);

        verify(realmService, never()).configureSmtp(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void smtpHostWithoutFromFailsBeforeAnyCallAndNamesTheVariable(String blankFrom) {
        when(smtp.host()).thenReturn(Optional.of("smtp.example.com"));
        when(smtp.from()).thenReturn(Optional.of(blankFrom));

        assertFromRequired();
    }

    @Test
    void smtpHostWithAbsentFromFailsBeforeAnyCallAndNamesTheVariable() {
        when(smtp.host()).thenReturn(Optional.of("smtp.example.com"));

        assertFromRequired();
    }

    private void assertFromRequired() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> bootstrap.onStart(null));

        assertTrue(e.getMessage().contains("ORGKEEP_SMTP_FROM"));
        verifyNoInteractions(realmService, adminAccess);
    }

    @Test
    void smtpHostAndFromAreWrittenOnTheRealm() {
        existingRealm();
        when(smtp.host()).thenReturn(Optional.of("smtp.example.com"));
        when(smtp.from()).thenReturn(Optional.of("no-reply@example.com"));
        when(smtp.port()).thenReturn(587);

        bootstrap.onStart(null);

        verify(realmService).configureSmtp("acme", new SmtpSettings("smtp.example.com", 587, "no-reply@example.com",
                null, null, null, false, false));
    }

    @Test
    void starttlsIsWrittenWhenConfiguredAndSslIsOff() {
        existingRealm();
        when(smtp.host()).thenReturn(Optional.of("smtp.example.com"));
        when(smtp.from()).thenReturn(Optional.of("no-reply@example.com"));
        when(smtp.starttls()).thenReturn(true);

        bootstrap.onStart(null);

        verify(realmService).configureSmtp("acme", new SmtpSettings("smtp.example.com", 25, "no-reply@example.com",
                null, null, null, true, false));
    }

    @Test
    void sslWinsOverStarttls() {
        existingRealm();
        when(smtp.host()).thenReturn(Optional.of("smtp.example.com"));
        when(smtp.from()).thenReturn(Optional.of("no-reply@example.com"));
        when(smtp.port()).thenReturn(465);
        when(smtp.starttls()).thenReturn(true);
        when(smtp.ssl()).thenReturn(true);

        bootstrap.onStart(null);

        verify(realmService).configureSmtp("acme", new SmtpSettings("smtp.example.com", 465, "no-reply@example.com",
                null, null, null, false, true));
    }

    private void existingRealm() {
        when(adminAccess.probe()).thenReturn(Probe.OK);
        when(realmService.exists("acme")).thenReturn(true);
    }

    // ---- Dashboard client ----

    @Test
    void createsOrRepairsTheDashboardClientWhenTheUrlIsSet() {
        existingRealm();
        when(dashboard.url()).thenReturn(Optional.of("https://dashboard.acme.test/"));
        when(dashboard.clientId()).thenReturn("orgkeep-dashboard");
        when(dashboard.loginTheme()).thenReturn(Optional.of("orgkeep"));

        bootstrap.onStart(null);

        // the trailing slash is stripped
        verify(realmService).ensureDashboardClient("acme",
                new DashboardClientSettings("orgkeep-dashboard", "https://dashboard.acme.test", "orgkeep"));
        verify(realmService, never()).setLoginTheme(any(), any(), any());
    }

    @Test
    void withoutTheUrlTheClientIsLeftAloneAndOnlyTheThemeIsSet() {
        existingRealm();
        when(dashboard.url()).thenReturn(Optional.empty());
        when(dashboard.clientId()).thenReturn("orgkeep-dashboard");
        when(dashboard.loginTheme()).thenReturn(Optional.of("orgkeep"));

        bootstrap.onStart(null);

        verify(realmService, never()).ensureDashboardClient(any(), any());
        verify(realmService).setLoginTheme("acme", "orgkeep-dashboard", "orgkeep");
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://example.com", "https://a.com/path", "https://a.com/*", "https://user@a.com",
            "ftp://a.com"})
    void anInvalidDashboardUrlFailsBeforeAnyCall(String url) {
        when(dashboard.url()).thenReturn(Optional.of(url));

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> bootstrap.onStart(null));

        assertTrue(e.getMessage().contains("ORGKEEP_DASHBOARD_URL"), e.getMessage());
        verifyNoInteractions(adminAccess, realmService, realmBootstrap);
    }

    // ---- Login security (#36) ----

    @Test
    void aWrongLoginSecurityValueFailsBeforeAnyCall() {
        when(configuredLoginSecurity.configured())
                .thenThrow(new IllegalStateException("orgkeep.login.brute-force.max-failures (ORGKEEP_LOGIN_BRUTE_FORCE_MAX_FAILURES) must be at least 1, got 0"));

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> bootstrap.onStart(null));

        assertTrue(e.getMessage().contains("ORGKEEP_LOGIN_BRUTE_FORCE_MAX_FAILURES"), e.getMessage());
        verifyNoInteractions(adminAccess, realmService, realmBootstrap);
    }

    @Test
    void existingRealmAppliesTheConfiguredLoginSecurityAfterGrantingConsoleAccess() {
        existingRealm();
        LoginSecuritySettings settings = new LoginSecuritySettings(0, null, null, null, null, null, null);
        when(configuredLoginSecurity.configured()).thenReturn(settings);

        bootstrap.onStart(null);

        InOrder order = inOrder(realmService);
        order.verify(realmService).enforceAdminRights("acme", "orgkeep-admin");
        order.verify(realmService).configureLoginSecurity("acme", settings);
    }

    @Test
    void newRealmWithAnOwnerPasswordTooShortFailsAndCreatesNothing() {
        when(credentialsSource.read()).thenReturn(Optional.of(MASTER));
        when(adminAccess.probe()).thenReturn(Probe.REALM_NOT_FOUND);
        when(owner.password()).thenReturn(Optional.of("short"));
        when(configuredLoginSecurity.effectiveMinLength()).thenReturn(12);

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> bootstrap.onStart(null));

        assertTrue(e.getMessage().contains("ORGKEEP_OWNER_PASSWORD"), e.getMessage());
        assertTrue(e.getMessage().contains("ORGKEEP_LOGIN_PASSWORD_MIN_LENGTH"), e.getMessage());
        verifyNoInteractions(realmBootstrap);
    }

    // owner@acme.test is the email set in setUp()
    @Test
    void newRealmWithAnOwnerPasswordEqualToTheEmailFailsIgnoringCase() {
        when(credentialsSource.read()).thenReturn(Optional.of(MASTER));
        when(adminAccess.probe()).thenReturn(Probe.REALM_NOT_FOUND);
        when(owner.password()).thenReturn(Optional.of("OWNER@ACME.TEST"));
        when(configuredLoginSecurity.effectiveMinLength()).thenReturn(12);

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> bootstrap.onStart(null));

        assertTrue(e.getMessage().contains("ORGKEEP_OWNER_PASSWORD"), e.getMessage());
        verifyNoInteractions(realmBootstrap);
    }

    @Test
    void newRealmWithAStrongEnoughOwnerPasswordIsCreated() {
        when(credentialsSource.read()).thenReturn(Optional.of(MASTER));
        when(adminAccess.probe()).thenReturn(Probe.REALM_NOT_FOUND, Probe.OK);
        when(owner.password()).thenReturn(Optional.of("a-strong-enough-password"));
        when(configuredLoginSecurity.effectiveMinLength()).thenReturn(12);

        bootstrap.onStart(null);

        verify(realmBootstrap).createWithBootstrapAdmin(any(CreateRealmRequest.class),
                eq(new AdminClient("orgkeep-admin", "the-secret")), eq(MASTER));
    }
}
