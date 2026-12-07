package org.orgkeep.components.organisation.twofactor;

import jakarta.inject.Singleton;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * TOTP (RFC 6238 over HOTP, RFC 4226), no Keycloak involved. The key is the <b>UTF-8 bytes of the secret
 * text</b>, not a decoded Base32: that is what Keycloak does with the {@code secretData.value} it stores (measured),
 * so an authenticator app must be given the Base32 of those bytes ({@link #base32}). The clock is a constructor
 * parameter, for tests.
 */
@Singleton
class Totp {
    private static final String SECRET_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    static final int SECRET_LENGTH = 20;

    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    Totp() {
        this(Clock.systemUTC());
    }

    Totp(Clock clock) {
        this.clock = clock;
    }

    /** 20 characters of [A-Za-z0-9], the shape of the secrets Keycloak generates itself. */
    String newSecret() {
        StringBuilder secret = new StringBuilder(SECRET_LENGTH);
        for (int i = 0; i < SECRET_LENGTH; i++) {
            secret.append(SECRET_ALPHABET.charAt(random.nextInt(SECRET_ALPHABET.length())));
        }
        return secret.toString();
    }

    /**
     * Whether the code is the one of the current time step of the secret, or of one of the {@code window} steps
     * before or after it. Every step is computed and compared in constant time, whatever the outcome.
     *
     * @param macAlgorithm HmacSHA1, HmacSHA256 or HmacSHA512 (the realm's OTP policy)
     */
    boolean matches(String secret, String code, String macAlgorithm, int digits, int period, int window) {
        long counter = clock.instant().getEpochSecond() / period;
        byte[] given = code.getBytes(StandardCharsets.UTF_8);
        boolean found = false;
        for (long step = counter - window; step <= counter + window; step++) {
            byte[] expected = code(secret, macAlgorithm, digits, step).getBytes(StandardCharsets.UTF_8);
            found |= MessageDigest.isEqual(expected, given);
        }
        return found;
    }

    /** The code of one counter value, left-padded with zeros. */
    static String code(String secret, String macAlgorithm, int digits, long counter) {
        try {
            Mac mac = Mac.getInstance(macAlgorithm);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), macAlgorithm));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(counter).array());
            // dynamic truncation
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24)
                    | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8)
                    | (hash[offset + 3] & 0xff);
            long modulo = 1;
            for (int i = 0; i < digits; i++) {
                modulo *= 10;
            }
            return String.format("%0" + digits + "d", binary % modulo);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot compute a one-time password with " + macAlgorithm, e);
        }
    }

    /** RFC 4648 Base32 of the UTF-8 bytes of the text, without padding. */
    static String base32(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        StringBuilder out = new StringBuilder();
        int buffer = 0;
        int bits = 0;
        for (byte b : bytes) {
            buffer = (buffer << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) {
                out.append(BASE32_ALPHABET.charAt((buffer >> (bits - 5)) & 0x1f));
                bits -= 5;
            }
        }
        if (bits > 0) {
            out.append(BASE32_ALPHABET.charAt((buffer << (5 - bits)) & 0x1f));
        }
        return out.toString();
    }
}
