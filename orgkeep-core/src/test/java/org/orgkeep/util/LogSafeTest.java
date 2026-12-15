package org.orgkeep.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Plain unit test: the helper is a static function, no Quarkus needed. */
class LogSafeTest {

    @Test
    void normalValueIsUnchanged() {
        assertEquals("acme-corp", LogSafe.of("acme-corp"));
        assertEquals("jean.dupont@example.org", LogSafe.of("jean.dupont@example.org"));
        assertEquals("élan 42", LogSafe.of("élan 42"));
    }

    @Test
    void lineBreaksAreReplaced() {
        assertEquals("acme_INFO fake", LogSafe.of("acme\nINFO fake"));
        assertEquals("acme_INFO fake", LogSafe.of("acme\rINFO fake"));
        assertEquals("acme__INFO fake", LogSafe.of("acme\r\nINFO fake"));
    }

    @Test
    void unicodeLineSeparatorsAreReplaced() {
        // written as code points so the source file holds no invisible character
        String value = "a" + (char) 0x0085 + "b" + (char) 0x2028 + "c" + (char) 0x2029 + "d";
        assertEquals("a_b_c_d", LogSafe.of(value));
    }

    @Test
    void otherControlCharactersAreReplaced() {
        String result = LogSafe.of("a\tb\u0000c\u001bd\u007fe");
        assertEquals("a_b_c_d_e", result);
        assertFalse(result.chars().anyMatch(Character::isISOControl));
    }

    @Test
    void nullGivesTheTextNull() {
        assertEquals("null", LogSafe.of(null));
    }

    @Test
    void nonStringValueIsUsedThroughItsToString() {
        assertEquals("[a_b, c]", LogSafe.of(java.util.List.of("a\nb", "c")));
    }
}
