package org.orgkeep.lifecycle;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.orgkeep.config.OrgkeepConfig;
import org.orgkeep.repository.keycloak.KeycloakUsers;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Plain JUnit, like ProductionSettingsCheckTest: the WARNs are captured through a java.util.logging Handler.
 */
class RealmOwnerTwoFactorCheckTest {
    private final OrgkeepConfig config = mock(OrgkeepConfig.class);
    private final OrgkeepConfig.Dashboard dashboard = mock(OrgkeepConfig.Dashboard.class);
    private final OrgkeepConfig.Demo demo = mock(OrgkeepConfig.Demo.class);
    private final KeycloakUsers users = mock(KeycloakUsers.class);
    private final RealmOwnerTwoFactorCheck check = new RealmOwnerTwoFactorCheck(config, users);

    private final List<LogRecord> records = new CopyOnWriteArrayList<>();
    private final Logger logger = Logger.getLogger(RealmOwnerTwoFactorCheck.class.getName());
    private final Handler handler = new Handler() {
        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

    private final UserRepresentation owner = new UserRepresentation();

    @BeforeEach
    void setUp() {
        when(config.dashboard()).thenReturn(dashboard);
        when(config.demo()).thenReturn(demo);
        when(dashboard.url()).thenReturn(Optional.of("https://iam.acme.test"));
        when(demo.enabled()).thenReturn(false);
        owner.setId("owner-id");
        owner.setUsername("alice");
        when(users.findByUsername("acme", "alice")).thenReturn(Optional.of(owner));
        when(users.credentials("acme", "owner-id")).thenReturn(List.of(credential("password")));
        logger.addHandler(handler);
    }

    @AfterEach
    void tearDown() {
        logger.removeHandler(handler);
    }

    @Test
    void warnsWithoutASecondFactorInProduction() {
        run();

        assertEquals(1, warnings().size());
        String message = warnings().get(0).getMessage();
        assertTrue(message.contains("no two-factor authentication"), message);
    }

    @Test
    void findsTheOwnerByEmailWithoutUsername() {
        when(users.findIdByEmail("acme", "alice@acme.test")).thenReturn(Optional.of("owner-id"));
        when(users.find("acme", "owner-id")).thenReturn(Optional.of(owner));

        check.check("acme", Optional.empty(), "alice@acme.test");

        assertEquals(1, warnings().size());
    }

    @Test
    void doesNotWarnWithAnHttpDashboardUrl() {
        when(dashboard.url()).thenReturn(Optional.of("http://localhost:8284"));

        run();

        assertNoWarningNorCall();
    }

    @Test
    void doesNotWarnWithoutDashboardUrl() {
        when(dashboard.url()).thenReturn(Optional.empty());

        run();

        assertNoWarningNorCall();
    }

    @Test
    void doesNotWarnInDemoMode() {
        when(demo.enabled()).thenReturn(true);

        run();

        assertNoWarningNorCall();
    }

    @Test
    void doesNotWarnWithAnOtpCredential() {
        when(users.credentials("acme", "owner-id")).thenReturn(List.of(credential("password"), credential("otp")));

        run();

        assertTrue(warnings().isEmpty());
    }

    @Test
    void doesNotWarnWhenTheEnrolmentIsPending() {
        owner.setRequiredActions(List.of("CONFIGURE_TOTP"));

        run();

        assertTrue(warnings().isEmpty());
    }

    @Test
    void aKeycloakFailureDoesNotThrow() {
        when(users.credentials("acme", "owner-id")).thenThrow(new IllegalStateException("keycloak down"));

        assertDoesNotThrow(this::run);

        assertTrue(warnings().stream().noneMatch(r -> r.getMessage().contains("no two-factor")));
        assertEquals(1, warnings().stream().filter(r -> r.getMessage().startsWith("Could not check")).count());
    }

    @Test
    void doesNotWarnWhenTheOwnerIsNotFound() {
        when(users.findByUsername("acme", "alice")).thenReturn(Optional.empty());

        run();

        assertTrue(warnings().isEmpty());
        verify(users, never()).credentials(any(), any());
    }

    private void run() {
        check.check("acme", Optional.of("alice"), "alice@acme.test");
    }

    private void assertNoWarningNorCall() {
        assertTrue(warnings().isEmpty());
        verifyNoInteractions(users);
    }

    private List<LogRecord> warnings() {
        return records.stream().filter(r -> r.getLevel().intValue() >= Level.WARNING.intValue()).toList();
    }

    private static CredentialRepresentation credential(String type) {
        CredentialRepresentation credential = new CredentialRepresentation();
        credential.setType(type);
        return credential;
    }
}
