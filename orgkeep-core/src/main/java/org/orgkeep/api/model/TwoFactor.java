package org.orgkeep.api.model;

/**
 * Names of the two-factor authentication setup of a realm (see TwoFactorRealmSetup): two realm roles mapped on the
 * root group /{org} of an organisation, the browser flow that reads them, and the realm attribute of the "all
 * organisations" setting. Neutral names: nothing here reveals Orgkeep to a user.
 */
public final class TwoFactor {
    /** Mapped by the org admin (or the realm owner acting as one): the members of the org need a second factor. */
    public static final String REQUIRED_ROLE = "otp-required";
    /** Mapped by the realm owner only, composite of {@link #REQUIRED_ROLE}: the org admin cannot lift it. */
    public static final String ENFORCED_ROLE = "otp-enforced";
    public static final String FLOW_ALIAS = "browser-org-otp";
    /** Realm attribute, "true" when the realm owner imposes the second factor on every organisation. Absent means off. */
    public static final String ALL_ORGS_ATTRIBUTE = "two-factor-all-organisations";

    /** The type of Keycloak's one-time password credentials (TOTP and HOTP). */
    public static final String OTP_CREDENTIAL = "otp";

    /** Who changed a policy, in the events. */
    public static final String SOURCE_ORG_ADMIN = "ORG_ADMIN";
    public static final String SOURCE_REALM_OWNER = "REALM_OWNER";

    private TwoFactor() {
    }
}
