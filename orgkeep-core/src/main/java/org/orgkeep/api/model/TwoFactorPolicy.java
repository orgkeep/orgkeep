package org.orgkeep.api.model;

/**
 * The second factor policy of an organisation.
 *
 * @param required         the effective policy: otp-required or otp-enforced is mapped on /{org}
 * @param enforced         otp-enforced is mapped: only the realm owner can lift it
 * @param allOrganisations the realm's setting "all organisations", so that a screen can explain why enforced cannot be lifted
 */
public record TwoFactorPolicy(boolean required, boolean enforced, boolean allOrganisations) { }
