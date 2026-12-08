package org.orgkeep.components.organisation.usergroup.team;

import org.junit.jupiter.api.Test;
import org.orgkeep.api.model.QuotaCycle;
import org.orgkeep.api.model.QuotaLimit;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Plain unit test, no Quarkus. The pool string is the format of the token: its exact form (keys, order) is part of the
 * contract, and Keycloak only merges identical values, so the same pool must always give the same string.
 */
class TeamClaimsTest {

    // a hard pool has no "limit" key: the default is not written, and pools written before the rule read as hard
    @Test
    void aHardPoolHasNoLimitKey() {
        assertEquals("{\"pool\":\"/\",\"quota\":1000,\"cycle\":\"monthly\"}",
                TeamClaims.pool("/", 1000, QuotaLimit.HARD, QuotaCycle.MONTHLY));
    }

    // soft: "limit" sits between "quota" and "cycle"
    @Test
    void aSoftPoolHasLimitSoftBetweenQuotaAndCycle() {
        assertEquals("{\"pool\":\"/\",\"quota\":1000,\"limit\":\"soft\",\"cycle\":\"monthly\"}",
                TeamClaims.pool("/", 1000, QuotaLimit.SOFT, QuotaCycle.MONTHLY));
    }

    // deduplication of the pool of the org carried by several teams
    @Test
    void theSameArgumentsGiveTheSameString() {
        assertEquals(TeamClaims.pool("/", 5, QuotaLimit.SOFT, QuotaCycle.DAILY),
                TeamClaims.pool("/", 5, QuotaLimit.SOFT, QuotaCycle.DAILY));
        assertEquals("{\"pool\":\"/ops\",\"quota\":50,\"cycle\":\"daily\"}",
                TeamClaims.pool("/ops", 50, QuotaLimit.HARD, QuotaCycle.DAILY));
    }
}
