package org.orgkeep.api.model;

import java.util.regex.Pattern;

/**
 * Names and rules of the integrator attributes of an organisation (see docs/design/organisations.md): free key /
 * value pairs the realm owner sets on an organisation to link it to its own customer (a CRM id, a billing id, a
 * contract reference...), optionally exposed in the tokens of its members and service accounts.
 */
public final class OrgAttributes {
    /** snake_case, 1 to 40 characters. Possessive quantifiers ({@code *+}/{@code ++}) avoid the catastrophic
     * backtracking a greedy nested repetition would allow on a long, almost-matching input: they match the exact
     * same strings as the greedy form, just without giving the backtracker a choice to retry. */
    public static final String KEY_REGEXP = "^[a-z][a-z0-9]*+(?:_[a-z0-9]++)*+$";
    public static final int MAX_KEY_LENGTH = 40;
    /** 1 to 255 characters, no control character, no '"' (it would break Keycloak's quoted q= search syntax). */
    public static final String VALUE_REGEXP = "^[^\\p{Cntrl}\"]+$";
    public static final int MAX_VALUE_LENGTH = 255;
    /** Distinct keys per organisation: Orgkeep's own attributes (max-members, assigned-products...) do not count. */
    public static final int MAX_PER_ORG = 20;
    /** Exposed keys for the whole realm. */
    public static final int MAX_EXPOSED = 10;
    /** Prefix of the claim an exposed key is put under: "org.<key>" ("org": {"<key>": "<value>"}). */
    public static final String CLAIM_PREFIX = "org.";
    /**
     * Prefix of the group mirror attribute (see IntegratorAttributes.mirror): a plain integrator key (e.g.
     * "website", "locale") would also be read by Keycloak's native "profile" scope mappers
     * (oidc-usermodel-attribute-mapper on the exact same snake_case names), which would leak a non-exposed
     * attribute into every member's ID token, access token and userinfo through a scope Orgkeep never controls.
     * This prefix can never collide with a native mapper's user.attribute, since "." is not valid in
     * {@link #KEY_REGEXP}.
     */
    public static final String GROUP_MIRROR_PREFIX = "attr.";

    private static final Pattern KEY_PATTERN = Pattern.compile(KEY_REGEXP);

    private OrgAttributes() {
    }

    /**
     * Tells an integrator attribute of a Keycloak Organization apart from Orgkeep's own (max-members,
     * assigned-products, disabled-members...): a key matching this format, at most {@value #MAX_KEY_LENGTH}
     * characters. Rule to keep from now on: every attribute Orgkeep itself writes on an Organization contains a
     * "-", which this snake_case format never does.
     */
    public static boolean isIntegratorKey(String name) {
        return name.length() <= MAX_KEY_LENGTH && KEY_PATTERN.matcher(name).matches();
    }

    /** Name of the group attribute that mirrors this integrator key (see IntegratorAttributes.mirror). */
    public static String mirrorAttribute(String key) {
        return GROUP_MIRROR_PREFIX + key;
    }

    /** Whether this group attribute name is the mirror of an integrator key. */
    public static boolean isMirrorAttribute(String name) {
        return name.startsWith(GROUP_MIRROR_PREFIX) && isIntegratorKey(name.substring(GROUP_MIRROR_PREFIX.length()));
    }
}
