package org.orgkeep.components.realm.loginsecurity;

import org.orgkeep.api.model.LoginSecuritySettings;
import org.orgkeep.config.OrgkeepConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Plain JUnit with the configuration mocked: no Quarkus needed to check the conversions (durations to seconds,
 * fractions dropped) and the checks (each refused value names its property and its environment variable).
 */
class ConfiguredLoginSecurityTest {
    private final OrgkeepConfig config = mock(OrgkeepConfig.class);
    private final OrgkeepConfig.Login login = mock(OrgkeepConfig.Login.class);
    private final OrgkeepConfig.Login.BruteForce bruteForce = mock(OrgkeepConfig.Login.BruteForce.class);

    private final ConfiguredLoginSecurity configuredLoginSecurity = new ConfiguredLoginSecurity(config);

    @BeforeEach
    void setUp() {
        when(config.login()).thenReturn(login);
        when(login.bruteForce()).thenReturn(bruteForce);
        when(login.passwordMinLength()).thenReturn(Optional.empty());
        when(login.resetPassword()).thenReturn(Optional.empty());
        when(bruteForce.enabled()).thenReturn(Optional.empty());
        when(bruteForce.maxFailures()).thenReturn(Optional.empty());
        when(bruteForce.waitIncrement()).thenReturn(Optional.empty());
        when(bruteForce.maxWait()).thenReturn(Optional.empty());
        when(bruteForce.failureReset()).thenReturn(Optional.empty());
    }

    @Test
    void nothingSetGivesEveryComponentNull() {
        LoginSecuritySettings settings = configuredLoginSecurity.configured();

        assertTrue(settings.isEmpty());
    }

    @Test
    void durationsAreConvertedToSecondsAndFractionsAreDropped() {
        when(bruteForce.waitIncrement()).thenReturn(Optional.of(Duration.ofSeconds(90).plusMillis(500)));
        when(bruteForce.maxWait()).thenReturn(Optional.of(Duration.ofMinutes(20)));
        when(bruteForce.failureReset()).thenReturn(Optional.of(Duration.ofHours(6)));

        LoginSecuritySettings settings = configuredLoginSecurity.configured();

        assertEquals(90, settings.waitIncrementSeconds());
        assertEquals(1200, settings.maxWaitSeconds());
        assertEquals(21600, settings.failureResetSeconds());
    }

    @Test
    void orDefaultsFillsEveryUnsetComponent() {
        when(login.passwordMinLength()).thenReturn(Optional.of(20));

        LoginSecuritySettings forCreation = configuredLoginSecurity.forCreation();

        assertEquals(20, forCreation.passwordMinLength());
        assertEquals(LoginSecuritySettings.DEFAULTS.resetPasswordAllowed(), forCreation.resetPasswordAllowed());
        assertEquals(LoginSecuritySettings.DEFAULTS.bruteForceEnabled(), forCreation.bruteForceEnabled());
        assertEquals(LoginSecuritySettings.DEFAULTS.maxFailures(), forCreation.maxFailures());
    }

    @Test
    void effectiveMinLengthIsTheConfiguredOneOrTheDefault() {
        assertEquals(12, configuredLoginSecurity.effectiveMinLength());

        when(login.passwordMinLength()).thenReturn(Optional.of(0));
        assertEquals(0, configuredLoginSecurity.effectiveMinLength());
    }

    @Test
    void negativeMinLengthIsRefusedAndNamesTheVariable() {
        when(login.passwordMinLength()).thenReturn(Optional.of(-1));

        IllegalStateException e = assertThrows(IllegalStateException.class, configuredLoginSecurity::configured);

        assertTrue(e.getMessage().contains("orgkeep.login.password-min-length"), e.getMessage());
        assertTrue(e.getMessage().contains("ORGKEEP_LOGIN_PASSWORD_MIN_LENGTH"), e.getMessage());
    }

    @Test
    void zeroMaxFailuresIsRefusedAndNamesTheVariable() {
        when(bruteForce.maxFailures()).thenReturn(Optional.of(0));

        IllegalStateException e = assertThrows(IllegalStateException.class, configuredLoginSecurity::configured);

        assertTrue(e.getMessage().contains("orgkeep.login.brute-force.max-failures"), e.getMessage());
        assertTrue(e.getMessage().contains("ORGKEEP_LOGIN_BRUTE_FORCE_MAX_FAILURES"), e.getMessage());
    }

    @Test
    void aZeroDurationIsRefusedAndNamesTheVariable() {
        when(bruteForce.waitIncrement()).thenReturn(Optional.of(Duration.ZERO));

        IllegalStateException e = assertThrows(IllegalStateException.class, configuredLoginSecurity::configured);

        assertTrue(e.getMessage().contains("orgkeep.login.brute-force.wait-increment"), e.getMessage());
        assertTrue(e.getMessage().contains("ORGKEEP_LOGIN_BRUTE_FORCE_WAIT_INCREMENT"), e.getMessage());
    }

    @Test
    void aDurationOverIntegerMaxValueSecondsIsRefusedAndNamesTheVariable() {
        when(bruteForce.maxWait()).thenReturn(Optional.of(Duration.ofSeconds(Integer.MAX_VALUE + 1L)));

        IllegalStateException e = assertThrows(IllegalStateException.class, configuredLoginSecurity::configured);

        assertTrue(e.getMessage().contains("orgkeep.login.brute-force.max-wait"), e.getMessage());
        assertTrue(e.getMessage().contains("ORGKEEP_LOGIN_BRUTE_FORCE_MAX_WAIT"), e.getMessage());
    }
}
