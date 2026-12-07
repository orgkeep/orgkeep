package org.orgkeep.api.model;

/**
 * What the realm owner's site needs to show an authenticator app: the secret (to send back with the code), and the
 * otpauth URI to render as a QR code. Nothing is stored by Orgkeep between the two calls.
 *
 * @param secret     20 characters; Keycloak uses them as the raw key of the code (the URI carries their Base32)
 * @param otpauthUri the URI of the QR code
 * @param algorithm  SHA1, SHA256 or SHA512 (the realm's OTP policy)
 * @param digits     the realm's OTP policy
 * @param period     seconds, the realm's OTP policy
 */
public record TotpEnrolment(String secret, String otpauthUri, String algorithm, int digits, int period) { }
