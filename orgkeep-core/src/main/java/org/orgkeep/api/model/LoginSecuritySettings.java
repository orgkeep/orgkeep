package org.orgkeep.api.model;

/**
 * Login security values Orgkeep writes on a realm: the "Forgot password?" link, brute force protection (always
 * temporary: permanent lockout is never exposed, see RealmProvisioner), and the minimum length of the password
 * policy (the terms Orgkeep owns are length, notUsername and notEmail; every other term is kept, see
 * org.orgkeep.components.realm.loginsecurity.LoginSecurityMapper).
 * <p>
 * A null component is not set: {@link #orDefaults()} fills it with the code default applied when a realm is created.
 *
 * @param passwordMinLength    minimum password length, 0 = no password policy
 * @param resetPasswordAllowed "Forgot password?" on the login page
 * @param bruteForceEnabled    brute force protection
 * @param maxFailures          failed logins before a lock
 * @param waitIncrementSeconds added to the wait at each lock
 * @param maxWaitSeconds       longest wait
 * @param failureResetSeconds  failures are forgotten after this time without a failure
 */
public record LoginSecuritySettings(
    Integer passwordMinLength,
    Boolean resetPasswordAllowed,
    Boolean bruteForceEnabled,
    Integer maxFailures,
    Integer waitIncrementSeconds,
    Integer maxWaitSeconds,
    Integer failureResetSeconds) {

    /** Orgkeep's defaults at the creation of a realm: what a realm gets without any {@code orgkeep.login.*} configuration. */
    public static final LoginSecuritySettings DEFAULTS =
            new LoginSecuritySettings(12, true, true, 10, 60, 900, 43200);

    /** Each null component replaced by the one of {@link #DEFAULTS}. */
    public LoginSecuritySettings orDefaults() {
        return new LoginSecuritySettings(
                passwordMinLength != null ? passwordMinLength : DEFAULTS.passwordMinLength(),
                resetPasswordAllowed != null ? resetPasswordAllowed : DEFAULTS.resetPasswordAllowed(),
                bruteForceEnabled != null ? bruteForceEnabled : DEFAULTS.bruteForceEnabled(),
                maxFailures != null ? maxFailures : DEFAULTS.maxFailures(),
                waitIncrementSeconds != null ? waitIncrementSeconds : DEFAULTS.waitIncrementSeconds(),
                maxWaitSeconds != null ? maxWaitSeconds : DEFAULTS.maxWaitSeconds(),
                failureResetSeconds != null ? failureResetSeconds : DEFAULTS.failureResetSeconds());
    }

    /** True when every component is null: nothing to write on a realm. */
    public boolean isEmpty() {
        return passwordMinLength == null && resetPasswordAllowed == null && bruteForceEnabled == null
                && maxFailures == null && waitIncrementSeconds == null && maxWaitSeconds == null
                && failureResetSeconds == null;
    }
}
