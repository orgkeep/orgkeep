package org.orgkeep.api.model;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Plain unit tests, no Quarkus: the rule of a quota and the names of the attributes of an assignment group. The
 * attribute names matter because the rule of a feature ("quota-limit.search") must never be read as the quota of a
 * feature called "limit.search"-like by {@link OrgGroups#featureOfQuota}.
 */
class QuotaLimitTest {

    @Test
    void fromValueKnowsHardAndSoftOnly() {
        assertEquals(Optional.of(QuotaLimit.HARD), QuotaLimit.fromValue("hard"));
        assertEquals(Optional.of(QuotaLimit.SOFT), QuotaLimit.fromValue("soft"));
        assertTrue(QuotaLimit.fromValue("medium").isEmpty());
        assertTrue(QuotaLimit.fromValue(null).isEmpty());
    }

    // quota.<f> is the quota of a feature; quota-limit.<f> and quota-cycle.<f> have other prefixes: not a quota
    @Test
    void onlyQuotaDotFeatureIsTheQuotaOfAFeature() {
        assertEquals("search", OrgGroups.featureOfQuota("quota.search"));
        assertNull(OrgGroups.featureOfQuota("quota-limit.search"));
        assertNull(OrgGroups.featureOfQuota("quota-cycle.search"));
        assertNull(OrgGroups.featureOfQuota("quota-limit"));
        assertEquals("quota-limit.search", OrgGroups.featureQuotaLimitAttribute("search"));
    }
}
