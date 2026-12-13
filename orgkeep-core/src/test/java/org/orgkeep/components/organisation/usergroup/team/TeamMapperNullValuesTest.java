package org.orgkeep.components.organisation.usergroup.team;

import org.junit.jupiter.api.Test;
import org.orgkeep.api.model.TeamGrants;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Attributes read back from Keycloak can hold a null list of values: the mapper must not fail on them. */
class TeamMapperNullValuesTest {
    private final TeamMapper teamMapper = new TeamMapper() { };

    @Test
    void nullListOfFeaturesMeansNoFeatureListed() {
        Map<String, List<String>> attributes = new HashMap<>();
        attributes.put(TeamGrants.product("prod", "billing"), List.of(TeamGrants.LISTED_FEATURES));
        attributes.put(TeamGrants.features("prod", "billing"), null);

        assertEquals(List.of(), teamMapper.askedFeatures(attributes, "prod", "billing"));
    }

    @Test
    void nullAttributesMeansEveryFeatureIsAsked() {
        assertNull(teamMapper.askedFeatures(null, "prod", "billing"));
    }

    @Test
    void nullFeatureQuotaIsIgnored() {
        Map<String, List<String>> attributes = new HashMap<>();
        attributes.put(TeamGrants.featureQuota("prod", "billing", "search"), null);

        assertTrue(teamMapper.featureQuotas(attributes, "prod", "billing").isEmpty());
    }

    @Test
    void nullAttributesMeansNoAttribute() {
        assertFalse(teamMapper.gives(null, "prod", "billing"));
        assertTrue(teamMapper.featureQuotas(null, "prod", "billing").isEmpty());
        assertTrue(teamMapper.toTeamProducts(null, Map.of()).isEmpty());
        assertTrue(teamMapper.withoutProduct(null, "prod", "billing").isEmpty());
        assertTrue(teamMapper.withChoices(null, "prod", "billing", null, null, null, Map.of())
                .containsKey(TeamGrants.product("prod", "billing")));
    }
}
