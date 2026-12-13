package org.orgkeep.components.realm.loginsecurity;

import org.orgkeep.api.model.LoginSecuritySettings;
import org.mapstruct.Mapper;
import org.keycloak.representations.idm.RealmRepresentation;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Login security of a realm representation: the password policy (merged, Orgkeep owns only length, notUsername
 * and notEmail, see {@link #mergePolicy}), reset password link and brute force protection (always temporary).
 * Used at the creation of a realm ({@link #applyAtCreation}) and at each ON_PREM startup
 * ({@link #toUpdate}, by {@code RealmProvisionerImpl.configureLoginSecurity}).
 */
@Mapper(componentModel = "cdi")
public interface LoginSecurityMapper {
    /** Terms of the password policy that Orgkeep owns; every other term already there is kept. */
    Set<String> OWNED_TERMS = Set.of("length", "notUsername", "notEmail");

    /**
     * current with the owned terms ({@link #OWNED_TERMS}) replaced (or removed, with minLength 0) by Orgkeep's,
     * put first, every other term kept in its order. The id of a term is the text before its "(" (Keycloak may
     * write "notUsername(undefined)"). {@code null} or blank current: no term to keep. No term left: "".
     */
    default String mergePolicy(String current, int minLength) {
        List<String> kept = new ArrayList<>();
        for (String term : splitPolicy(current)) {
            if (!OWNED_TERMS.contains(termId(term))) {
                kept.add(term);
            }
        }
        List<String> terms = new ArrayList<>();
        if (minLength > 0) {
            terms.add("length(" + minLength + ")");
            terms.add("notUsername");
            terms.add("notEmail");
        }
        terms.addAll(kept);
        return String.join(" and ", terms);
    }

    /** Same terms, order ignored; a term and the same term with "(undefined)" are equal; null and "" are equal. */
    default boolean samePolicy(String a, String b) {
        return normalizedTerms(a).equals(normalizedTerms(b));
    }

    /**
     * Sets every login security field: reset password, brute force (always temporary: permanentLockout=false,
     * maxTemporaryLockouts=0), and the password policy with settings.passwordMinLength() (settings already has its
     * defaults, see LoginSecuritySettings.orDefaults()).
     */
    default void applyAtCreation(RealmRepresentation realm, LoginSecuritySettings settings) {
        realm.setResetPasswordAllowed(settings.resetPasswordAllowed());
        realm.setBruteForceProtected(settings.bruteForceEnabled());
        realm.setPermanentLockout(false);
        realm.setMaxTemporaryLockouts(0);
        realm.setFailureFactor(settings.maxFailures());
        realm.setWaitIncrementSeconds(settings.waitIncrementSeconds());
        realm.setMaxFailureWaitSeconds(settings.maxWaitSeconds());
        realm.setMaxDeltaTimeSeconds(settings.failureResetSeconds());
        realm.setPasswordPolicy(mergePolicy(null, settings.passwordMinLength()));
    }

    /**
     * A new, otherwise empty representation with only the fields of configured that are non-null and differ from
     * current; null when nothing differs. permanentLockout and maxTemporaryLockouts are never set: Orgkeep never
     * exposes permanent lockout, an operator who wants it sets it in the Keycloak console.
     */
    default RealmRepresentation toUpdate(RealmRepresentation current, LoginSecuritySettings configured) {
        RealmRepresentation update = new RealmRepresentation();
        boolean changed = false;
        if (configured.resetPasswordAllowed() != null
                && !configured.resetPasswordAllowed().equals(current.isResetPasswordAllowed())) {
            update.setResetPasswordAllowed(configured.resetPasswordAllowed());
            changed = true;
        }
        if (configured.bruteForceEnabled() != null
                && !configured.bruteForceEnabled().equals(current.isBruteForceProtected())) {
            update.setBruteForceProtected(configured.bruteForceEnabled());
            changed = true;
        }
        if (configured.maxFailures() != null && !configured.maxFailures().equals(current.getFailureFactor())) {
            update.setFailureFactor(configured.maxFailures());
            changed = true;
        }
        if (configured.waitIncrementSeconds() != null
                && !configured.waitIncrementSeconds().equals(current.getWaitIncrementSeconds())) {
            update.setWaitIncrementSeconds(configured.waitIncrementSeconds());
            changed = true;
        }
        if (configured.maxWaitSeconds() != null
                && !configured.maxWaitSeconds().equals(current.getMaxFailureWaitSeconds())) {
            update.setMaxFailureWaitSeconds(configured.maxWaitSeconds());
            changed = true;
        }
        if (configured.failureResetSeconds() != null
                && !configured.failureResetSeconds().equals(current.getMaxDeltaTimeSeconds())) {
            update.setMaxDeltaTimeSeconds(configured.failureResetSeconds());
            changed = true;
        }
        if (configured.passwordMinLength() != null) {
            String merged = mergePolicy(current.getPasswordPolicy(), configured.passwordMinLength());
            if (!samePolicy(current.getPasswordPolicy(), merged)) {
                update.setPasswordPolicy(merged);
                changed = true;
            }
        }
        return changed ? update : null;
    }

    private static List<String> splitPolicy(String policy) {
        if (policy == null || policy.isBlank()) {
            return List.of();
        }
        return splitOnAnd(policy).stream().map(String::trim).toList();
    }

    /**
     * Splits on the word "and" surrounded by whitespace (at least one character each side), in one linear pass. Same pieces
     * as String.split("\\s+and\\s+"): a leading separator gives a leading empty piece, trailing empty pieces are dropped.
     * A regex is avoided on purpose: backtracking over whitespace runs is super-linear.
     */
    static List<String> splitOnAnd(String policy) {
        List<String> pieces = new ArrayList<>();
        int length = policy.length();
        int pieceStart = 0;
        int i = 0;
        while (i < length) {
            if (!isRegexSpace(policy.charAt(i))) {
                i++;
                continue;
            }
            int word = i;
            while (word < length && isRegexSpace(policy.charAt(word))) {
                word++;
            }
            int after = word + 3;
            if (policy.startsWith("and", word) && after < length && isRegexSpace(policy.charAt(after))) {
                while (after < length && isRegexSpace(policy.charAt(after))) {
                    after++;
                }
                pieces.add(policy.substring(pieceStart, i));
                pieceStart = after;
                i = after;
            } else {
                i = word;
            }
        }
        pieces.add(policy.substring(pieceStart));
        while (pieces.size() > 1 && pieces.get(pieces.size() - 1).isEmpty()) {
            pieces.remove(pieces.size() - 1);
        }
        if (pieces.size() == 1 && pieces.get(0).isEmpty() && pieceStart > 0) {
            pieces.clear();
        }
        return pieces;
    }

    /** Exactly the regex \s class: [ \t\n\x0B\f\r]. */
    private static boolean isRegexSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == 0x0B || c == '\f' || c == '\r';
    }

    private static String termId(String term) {
        int parenthesis = term.indexOf('(');
        return parenthesis < 0 ? term : term.substring(0, parenthesis);
    }

    /** Each term normalized: "x(undefined)" becomes "x" (Keycloak writes it for a term without a real value). */
    private static Set<String> normalizedTerms(String policy) {
        Set<String> terms = new LinkedHashSet<>();
        for (String term : splitPolicy(policy)) {
            terms.add(term.endsWith("(undefined)") ? termId(term) : term);
        }
        return terms;
    }
}
