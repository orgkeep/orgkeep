package org.orgkeep.api.events;

/**
 * Published on the Vert.x event bus when the second factor policy of an organisation is set (by an org admin, by the
 * realm owner, or for each organisation by the "all organisations" setting). Even a repeated call publishes it.
 *
 * @param required the effective policy after the change
 * @param enforced otp-enforced is mapped after the change
 * @param source   {@code ORG_ADMIN} or {@code REALM_OWNER} (see {@link org.orgkeep.api.model.TwoFactor})
 * @param by       the subject of the caller, null when the token has none
 */
public record TwoFactorPolicyChanged(String realm, String org, boolean required, boolean enforced, String source,
                                     String by) {
    public static final String ADDRESS = "orgkeep.two-factor-policy-changed";
}
