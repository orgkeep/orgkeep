package org.orgkeep.components.realm.loginsecurity;

import org.orgkeep.api.model.LoginSecuritySettings;
import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.RealmRepresentation;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Plain JUnit: mergePolicy and samePolicy are string manipulation, applyAtCreation and toUpdate only set fields on
 * a plain Keycloak representation. No Quarkus, no Keycloak needed.
 */
class LoginSecurityMapperTest {
    private final LoginSecurityMapper mapper = new LoginSecurityMapperImpl();

    // ---- mergePolicy

    @Test
    void nullOrBlankWithTwelveGivesTheThreeOwnedTerms() {
        assertEquals("length(12) and notUsername and notEmail", mapper.mergePolicy(null, 12));
        assertEquals("length(12) and notUsername and notEmail", mapper.mergePolicy("  ", 12));
    }

    @Test
    void existingOwnedAndConsoleTermsAreMergedWithTheOwnedOnesFirst() {
        String merged = mapper.mergePolicy("length(8) and passwordHistory(3)", 12);

        assertEquals("length(12) and notUsername and notEmail and passwordHistory(3)", merged);
    }

    @Test
    void anUndefinedParameterIsStillRecognisedAsOwned() {
        String merged = mapper.mergePolicy("notUsername(undefined) and digits(1)", 12);

        assertEquals("length(12) and notUsername and notEmail and digits(1)", merged);
    }

    @Test
    void zeroRemovesTheOwnedTermsAndKeepsTheOthers() {
        String merged = mapper.mergePolicy("length(8) and notUsername and notEmail and digits(1)", 0);

        assertEquals("digits(1)", merged);
    }

    @Test
    void zeroOnOnlyOwnedTermsGivesAnEmptyPolicy() {
        assertEquals("", mapper.mergePolicy("length(8) and notUsername and notEmail", 0));
    }

    // ---- samePolicy

    @Test
    void samePolicyIgnoresOrder() {
        assertTrue(mapper.samePolicy("length(12) and notUsername and notEmail", "notEmail and length(12) and notUsername"));
    }

    @Test
    void samePolicyIgnoresTheUndefinedParameter() {
        assertTrue(mapper.samePolicy("notUsername(undefined) and notEmail", "notUsername and notEmail"));
    }

    @Test
    void samePolicyTreatsNullAndBlankAsEqual() {
        assertTrue(mapper.samePolicy(null, ""));
        assertTrue(mapper.samePolicy("", "  "));
    }

    @Test
    void differentTermsAreNotTheSamePolicy() {
        assertFalse(mapper.samePolicy("length(12)", "length(8)"));
    }

    // ---- applyAtCreation

    @Test
    void applyAtCreationSetsEveryFieldOfDecisionOne() {
        RealmRepresentation realm = new RealmRepresentation();

        mapper.applyAtCreation(realm, LoginSecuritySettings.DEFAULTS);

        assertTrue(realm.isResetPasswordAllowed());
        assertTrue(realm.isBruteForceProtected());
        assertFalse(realm.isPermanentLockout());
        assertEquals(0, realm.getMaxTemporaryLockouts());
        assertEquals(10, realm.getFailureFactor());
        assertEquals(60, realm.getWaitIncrementSeconds());
        assertEquals(900, realm.getMaxFailureWaitSeconds());
        assertEquals(43200, realm.getMaxDeltaTimeSeconds());
        assertEquals("length(12) and notUsername and notEmail", realm.getPasswordPolicy());
    }

    // ---- toUpdate

    @Test
    void toUpdateIsNullWhenEverythingMatches() {
        RealmRepresentation current = realmMatchingDefaults();

        assertNull(mapper.toUpdate(current, LoginSecuritySettings.DEFAULTS));
    }

    @Test
    void toUpdateOnlyHasTheDifferingNonNullFieldsBruteForceIncluded() {
        RealmRepresentation current = realmMatchingDefaults();
        current.setFailureFactor(5);
        current.setResetPasswordAllowed(false);
        LoginSecuritySettings configured = new LoginSecuritySettings(null, true, null, 10, null, null, null);

        RealmRepresentation update = mapper.toUpdate(current, configured);

        assertTrue(update.isResetPasswordAllowed());
        assertEquals(10, update.getFailureFactor());
        assertNull(update.isBruteForceProtected());
        assertNull(update.getPasswordPolicy());
    }

    @Test
    void toUpdateNeverSetsPermanentLockout() {
        RealmRepresentation current = realmMatchingDefaults();
        current.setPermanentLockout(true);

        RealmRepresentation update = mapper.toUpdate(current, LoginSecuritySettings.DEFAULTS.orDefaults());

        assertNull(update, "nothing else differs: permanentLockout is never compared nor written");
    }

    @Test
    void splitOnAndHandlesEdgesLikeTheRegexSplit() {
        assertEquals(List.of("a", "b"), LoginSecurityMapper.splitOnAnd("a and b"));
        assertEquals(List.of("a", "b"), LoginSecurityMapper.splitOnAnd("a   \t and \n  b"));
        assertEquals(List.of("", "b"), LoginSecurityMapper.splitOnAnd(" and b"));
        assertEquals(List.of("a"), LoginSecurityMapper.splitOnAnd("a and "));
        assertEquals(List.of("band"), LoginSecurityMapper.splitOnAnd("band"));
        assertEquals(List.of("a andx b"), LoginSecurityMapper.splitOnAnd("a andx b"));
        assertEquals(List.of("a", "and b"), LoginSecurityMapper.splitOnAnd("a and and b"));
        assertEquals(List.of(), LoginSecurityMapper.splitOnAnd(" and "));
        assertEquals(List.of("a and"), LoginSecurityMapper.splitOnAnd("a and"));
    }

    private static RealmRepresentation realmMatchingDefaults() {
        RealmRepresentation realm = new RealmRepresentation();
        realm.setResetPasswordAllowed(true);
        realm.setBruteForceProtected(true);
        realm.setFailureFactor(10);
        realm.setWaitIncrementSeconds(60);
        realm.setMaxFailureWaitSeconds(900);
        realm.setMaxDeltaTimeSeconds(43200);
        realm.setPasswordPolicy("length(12) and notUsername and notEmail");
        return realm;
    }
}
