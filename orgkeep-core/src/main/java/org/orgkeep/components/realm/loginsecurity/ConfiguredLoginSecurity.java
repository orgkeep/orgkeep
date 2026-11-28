package org.orgkeep.components.realm.loginsecurity;

import org.orgkeep.api.model.LoginSecuritySettings;
import org.orgkeep.config.OrgkeepConfig;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;

import java.time.Duration;

/**
 * The {@code orgkeep.login.*} properties that are set, converted (durations to seconds) and checked; a property
 * left unset stays null. Read in both modes, with no branch on {@code orgkeep.mode}: {@code RealmProvisionerImpl}
 * reads it for every realm it creates (ON_PREM and SAAS), {@code OnPremiseBootstrap} reapplies it at each startup
 * (ON_PREM only).
 */
@ApplicationScoped
@RequiredArgsConstructor
public class ConfiguredLoginSecurity {
    private final OrgkeepConfig config;

    /**
     * The properties that are set, checked.
     *
     * @throws IllegalStateException if a value is refused: a negative minimum length, less than one failure
     *                                before a lock, or a duration shorter than one second or longer than
     *                                Integer.MAX_VALUE seconds. Names the property and its environment variable.
     */
    public LoginSecuritySettings configured() {
        OrgkeepConfig.Login login = config.login();
        OrgkeepConfig.Login.BruteForce bruteForce = login.bruteForce();
        Integer minLength = login.passwordMinLength()
                .map(value -> checkedAtLeast(value, 0, "orgkeep.login.password-min-length",
                        "ORGKEEP_LOGIN_PASSWORD_MIN_LENGTH"))
                .orElse(null);
        Integer maxFailures = bruteForce.maxFailures()
                .map(value -> checkedAtLeast(value, 1, "orgkeep.login.brute-force.max-failures",
                        "ORGKEEP_LOGIN_BRUTE_FORCE_MAX_FAILURES"))
                .orElse(null);
        Integer waitIncrement = bruteForce.waitIncrement()
                .map(value -> checkedSeconds(value, "orgkeep.login.brute-force.wait-increment",
                        "ORGKEEP_LOGIN_BRUTE_FORCE_WAIT_INCREMENT"))
                .orElse(null);
        Integer maxWait = bruteForce.maxWait()
                .map(value -> checkedSeconds(value, "orgkeep.login.brute-force.max-wait",
                        "ORGKEEP_LOGIN_BRUTE_FORCE_MAX_WAIT"))
                .orElse(null);
        Integer failureReset = bruteForce.failureReset()
                .map(value -> checkedSeconds(value, "orgkeep.login.brute-force.failure-reset",
                        "ORGKEEP_LOGIN_BRUTE_FORCE_FAILURE_RESET"))
                .orElse(null);
        return new LoginSecuritySettings(minLength, login.resetPassword().orElse(null),
                bruteForce.enabled().orElse(null), maxFailures, waitIncrement, maxWait, failureReset);
    }

    /** {@link #configured()} with the code defaults on top: what a realm is created with. */
    public LoginSecuritySettings forCreation() {
        return configured().orDefaults();
    }

    /** The minimum password length that will be enforced: {@code forCreation().passwordMinLength()}. */
    public int effectiveMinLength() {
        return forCreation().passwordMinLength();
    }

    /**
     * Whether the effective password policy would refuse this password for the realm's owner: shorter than
     * {@link #effectiveMinLength()}, or equal (ignoring case) to the username or the email. A minimum length of
     * 0 (no policy) never refuses. Shared by {@code RealmProvisionerImpl} (realm creation) and
     * {@code OnPremiseBootstrap} (startup, before the realm is created), which each throw their own exception.
     */
    public boolean ownerPasswordRefused(String password, String username, String email) {
        int min = effectiveMinLength();
        return min > 0 && (password.length() < min || password.equalsIgnoreCase(username) || password.equalsIgnoreCase(email));
    }

    private static int checkedAtLeast(int value, int min, String property, String variable) {
        if (value < min) {
            throw new IllegalStateException("%s (%s) must be at least %d, got %d".formatted(property, variable, min, value));
        }
        return value;
    }

    /** Fractions of a second are dropped (Keycloak stores seconds as integers). */
    private static int checkedSeconds(Duration duration, String property, String variable) {
        long seconds = duration.toSeconds();
        if (seconds < 1 || seconds > Integer.MAX_VALUE) {
            throw new IllegalStateException(("%s (%s) must be at least 1 second and at most %d seconds, got %ds")
                    .formatted(property, variable, Integer.MAX_VALUE, seconds));
        }
        return (int) seconds;
    }
}
