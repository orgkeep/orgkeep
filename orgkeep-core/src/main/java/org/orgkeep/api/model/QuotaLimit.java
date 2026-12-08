package org.orgkeep.api.model;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;
import java.util.Optional;

/**
 * What the API of the realm owner does when a quota pool is full. Orgkeep does not count the usage: the rule travels
 * in the token, next to the quota, for the API to apply.
 * <ul>
 *   <li>{@code HARD}: refuse the call past the quota. The default;</li>
 *   <li>{@code SOFT}: postpaid. The call goes through, the overage is unlimited, and the API records it to warn or
 *       bill.</li>
 * </ul>
 * Set by the realm owner on the assignment of a product to an organisation only: the pools of the teams are always
 * hard.
 */
@AllArgsConstructor
public enum QuotaLimit {
    HARD("hard"),
    SOFT("soft");

    /** Value stored in the Keycloak attribute (soft only), hence in the token. */
    @Getter
    private final String value;

    public static Optional<QuotaLimit> fromValue(String value) {
        return Arrays.stream(values())
                .filter(limit -> limit.value.equals(value))
                .findFirst();
    }
}
