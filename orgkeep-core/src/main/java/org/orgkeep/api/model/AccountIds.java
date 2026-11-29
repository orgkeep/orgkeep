package org.orgkeep.api.model;

/**
 * Names and rules of the account id (see docs/design/members.md): a free identifier the realm owner sets on a
 * member or a service account to link it to its own account (a CRM id, a billing id...), unique in the realm,
 * in the token (lightweight tokens included).
 */
public final class AccountIds {
    /** User-profile attribute holding the value. */
    public static final String ATTRIBUTE = "account-id";
    /** Claim it is put under, at the top level (not under "org": it describes the account, not the org). */
    public static final String CLAIM = "account_id";
    /** The org attribute value rule (OrgAttributes.VALUE_REGEXP), plus no space and no '/': Keycloak's unquoted
     * users q= search would split on a space, and the lookup path would split on a '/'. */
    public static final String VALUE_REGEXP = "^[^\\p{Cntrl}\" /]+$";
    public static final int MAX_LENGTH = 255;

    private AccountIds() {
    }
}
