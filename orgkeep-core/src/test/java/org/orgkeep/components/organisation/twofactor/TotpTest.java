package org.orgkeep.components.organisation.twofactor;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The code check, without Keycloak: the vectors of RFC 6238 appendix B (the secret strings are used as the key as
 * they are, which is what Keycloak does), the look-ahead window, and the shape of what is generated.
 */
class TotpTest {
    private static final String SHA1_KEY = "12345678901234567890";
    private static final String SHA256_KEY = "12345678901234567890123456789012";
    private static final String SHA512_KEY = "1234567890123456789012345678901234567890123456789012345678901234";

    @Test
    void rfc6238Vectors() {
        // time 59 s, then 1111111109 s, with 30 s steps and 8 digits
        assertEquals("94287082", Totp.code(SHA1_KEY, "HmacSHA1", 8, 59 / 30));
        assertEquals("46119246", Totp.code(SHA256_KEY, "HmacSHA256", 8, 59 / 30));
        assertEquals("90693936", Totp.code(SHA512_KEY, "HmacSHA512", 8, 59 / 30));
        assertEquals("07081804", Totp.code(SHA1_KEY, "HmacSHA1", 8, 1111111109L / 30));
        assertEquals("68084774", Totp.code(SHA256_KEY, "HmacSHA256", 8, 1111111109L / 30));
        assertEquals("25091201", Totp.code(SHA512_KEY, "HmacSHA512", 8, 1111111109L / 30));
    }

    @Test
    void codesAreLeftPaddedWithZeros() {
        // counter 0 of the SHA1 key gives 755224 (RFC 4226): six digits, so a short result must be padded
        assertEquals("755224", Totp.code(SHA1_KEY, "HmacSHA1", 6, 0));
        for (long counter = 0; counter < 200; counter++) {
            assertEquals(8, Totp.code(SHA1_KEY, "HmacSHA1", 8, counter).length());
        }
    }

    @Test
    void windowAcceptsTheNeighbouringStepsAndNoOther() {
        long now = 1_700_000_000L;
        Totp totp = at(now);
        long counter = now / 30;

        for (long offset = -1; offset <= 1; offset++) {
            assertTrue(totp.matches(SHA1_KEY, Totp.code(SHA1_KEY, "HmacSHA1", 6, counter + offset), "HmacSHA1", 6, 30, 1),
                    "offset " + offset);
        }
        assertFalse(totp.matches(SHA1_KEY, Totp.code(SHA1_KEY, "HmacSHA1", 6, counter + 2), "HmacSHA1", 6, 30, 1));
        assertFalse(totp.matches(SHA1_KEY, Totp.code(SHA1_KEY, "HmacSHA1", 6, counter - 2), "HmacSHA1", 6, 30, 1));
        // no window: the current step only
        assertFalse(totp.matches(SHA1_KEY, Totp.code(SHA1_KEY, "HmacSHA1", 6, counter + 1), "HmacSHA1", 6, 30, 0));
        assertTrue(totp.matches(SHA1_KEY, Totp.code(SHA1_KEY, "HmacSHA1", 6, counter), "HmacSHA1", 6, 30, 0));
    }

    @Test
    void aCodeOfAnotherSecretOrOfAnotherLengthIsRefused() {
        Totp totp = at(1_700_000_000L);
        String code = Totp.code(SHA1_KEY, "HmacSHA1", 6, 1_700_000_000L / 30);
        assertFalse(totp.matches("abcdefghijklmnopqrst", code, "HmacSHA1", 6, 30, 1));
        assertFalse(totp.matches(SHA1_KEY, code + "0", "HmacSHA1", 6, 30, 1));
    }

    @Test
    void generatedSecretsHaveTheShapeKeycloakUses() {
        Totp totp = new Totp();
        String first = totp.newSecret();
        assertTrue(first.matches("[A-Za-z0-9]{20}"), first);
        assertFalse(first.equals(totp.newSecret()));
    }

    @Test
    void base32OfTheUtf8BytesWithoutPadding() {
        // RFC 4648 vectors
        assertEquals("MZXW6YQ", Totp.base32("foob"));
        assertEquals("MZXW6YTB", Totp.base32("fooba"));
        assertEquals("MZXW6YTBOI", Totp.base32("foobar"));
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", Totp.base32(SHA1_KEY));
    }

    private static Totp at(long epochSeconds) {
        return new Totp(Clock.fixed(Instant.ofEpochSecond(epochSeconds), ZoneOffset.UTC));
    }
}
