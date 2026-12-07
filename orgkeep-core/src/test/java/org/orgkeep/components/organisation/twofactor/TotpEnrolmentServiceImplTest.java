package org.orgkeep.components.organisation.twofactor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** The otpauth URI the realm owner's site turns into a QR code (no Keycloak, no mock needed). */
class TotpEnrolmentServiceImplTest {

    @Test
    void uriCarriesTheBase32OfTheSecretAndTheRealmsPolicy() {
        String uri = TotpEnrolmentServiceImpl.otpauthUri("Acme", "claire@acme.test", "12345678901234567890",
                "SHA1", 6, 30);

        assertEquals("otpauth://totp/Acme:claire%40acme.test?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
                + "&digits=6&algorithm=SHA1&issuer=Acme&period=30", uri);
    }

    @Test
    void partsAreUrlEncoded() {
        String uri = TotpEnrolmentServiceImpl.otpauthUri("My Realm & Co", "a b@x.test", "12345678901234567890",
                "SHA256", 8, 60);

        assertEquals("otpauth://totp/My%20Realm%20%26%20Co:a%20b%40x.test?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
                + "&digits=8&algorithm=SHA256&issuer=My%20Realm%20%26%20Co&period=60", uri);
        assertFalse(uri.contains("+"));
    }

    @Test
    void algorithmNameIsTheOneOfAnOtpauthUri() {
        assertEquals("SHA1", TotpEnrolmentServiceImpl.shortAlgorithm("HmacSHA1"));
        assertEquals("SHA512", TotpEnrolmentServiceImpl.shortAlgorithm("HmacSHA512"));
    }
}
