package org.orgkeep.components.organisation.usergroup.team;

import org.junit.jupiter.api.Test;
import org.orgkeep.api.model.FeatureQuota;
import org.orgkeep.api.model.OrgProduct;
import org.orgkeep.api.model.QuotaCycle;
import org.orgkeep.api.model.QuotaLimit;
import org.orgkeep.api.model.TeamGrants;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The selection of what a team carries over to the new version of a product, without Keycloak: a pure function of the
 * attributes of the team and of the assignment of the new product to the org. The teams are built with the same
 * mapper that writes real ones.
 */
class TeamCarryOverTest {
    private static final String CATALOG = "prod";
    private static final String OLD = "billing";

    private final TeamMapper teamMapper = new TeamMapper() { };

    @Test
    void allStaysAll() {
        Map<String, List<String>> team = team(null, null, null, Map.of());

        TeamCarryOver.Choices choices = choices(team, false, false, simpleAssignment(List.of("read"), 10L, QuotaCycle.DAILY)).orElseThrow();

        assertNull(choices.features());
    }

    @Test
    void listedIsIntersectedWithTheFeaturesBoughtForTheNewProduct() {
        Map<String, List<String>> team = team(List.of("read", "export", "gone"), null, null, Map.of());

        // "export" exists but is not bought, "gone" is not a feature of the new product at all
        TeamCarryOver.Choices choices = choices(team, false, false, simpleAssignment(List.of("read", "search"), 10L, QuotaCycle.DAILY)).orElseThrow();

        assertEquals(List.of("read"), choices.features());
    }

    @Test
    void simpleToSimpleCopiesTheQuotaAndItsCycle() {
        Map<String, List<String>> team = team(null, 100L, QuotaCycle.MONTHLY, Map.of());

        TeamCarryOver.Choices choices = choices(team, false, false, simpleAssignment(List.of(), 500L, QuotaCycle.DAILY)).orElseThrow();

        assertEquals(100L, choices.quota());
        assertEquals(QuotaCycle.MONTHLY, choices.cycle());
    }

    @Test
    void aQuotaWithoutCycleTakesTheCycleOfTheOrg() {
        // a cycle removed outside of Orgkeep
        Map<String, List<String>> team = new java.util.HashMap<>(team(null, 100L, QuotaCycle.MONTHLY, Map.of()));
        team.remove(TeamGrants.quotaCycle(CATALOG, OLD));

        TeamCarryOver.Choices choices = choices(team, false, false, simpleAssignment(List.of(), 500L, QuotaCycle.YEARLY)).orElseThrow();

        assertEquals(100L, choices.quota());
        assertEquals(QuotaCycle.YEARLY, choices.cycle());
    }

    @Test
    void simpleToMeteredDropsTheTeamQuotaAndKeepsTheFeatures() {
        Map<String, List<String>> team = team(List.of("read"), 100L, QuotaCycle.MONTHLY, Map.of());

        TeamCarryOver.Choices choices = choices(team, false, true,
                meteredAssignment(List.of("read", "search"), Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY)))).orElseThrow();

        assertEquals(List.of("read"), choices.features());
        assertNull(choices.quota());
        assertNull(choices.cycle());
        assertTrue(choices.featureQuotas().isEmpty());
    }

    @Test
    void meteredToMeteredCopiesTheQuotaOfAFeatureStillGivenAndBought() {
        Map<String, List<String>> team = team(null, null, null, Map.of(
                "search", new FeatureQuota(50L, QuotaCycle.MONTHLY),
                "dig", new FeatureQuota(5L, QuotaCycle.MONTHLY)));
        OrgProduct assignment = meteredAssignment(List.of("search", "dig"), Map.of(
                "search", new FeatureQuota(200L, QuotaCycle.DAILY), "dig", new FeatureQuota(100L, QuotaCycle.DAILY)));

        TeamCarryOver.Choices choices = choices(team, true, true, assignment).orElseThrow();

        assertEquals(Map.of("search", new FeatureQuota(50L, QuotaCycle.MONTHLY), "dig", new FeatureQuota(5L, QuotaCycle.MONTHLY)),
                choices.featureQuotas());
        assertNull(choices.quota());
    }

    @Test
    void meteredToMeteredDropsAFeatureNotGivenAnyMore() {
        Map<String, List<String>> team = team(List.of("search", "dig"), null, null, Map.of(
                "search", new FeatureQuota(50L, QuotaCycle.MONTHLY), "dig", new FeatureQuota(5L, QuotaCycle.MONTHLY)));
        // "dig" is no longer bought for the new product
        OrgProduct assignment = meteredAssignment(List.of("search"), Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY)));

        TeamCarryOver.Choices choices = choices(team, true, true, assignment).orElseThrow();

        assertEquals(List.of("search"), choices.features());
        assertEquals(Map.of("search", new FeatureQuota(50L, QuotaCycle.MONTHLY)), choices.featureQuotas());
    }

    @Test
    void meteredToMeteredDropsAFeatureNotBought() {
        Map<String, List<String>> team = team(null, null, null, Map.of("dig", new FeatureQuota(5L, QuotaCycle.MONTHLY)));
        OrgProduct assignment = meteredAssignment(List.of("search"), Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY)));

        TeamCarryOver.Choices choices = choices(team, true, true, assignment).orElseThrow();

        assertTrue(choices.featureQuotas().isEmpty());
    }

    @Test
    void meteredToMeteredDropsAFeatureThatIsNotMeteredInTheNewProduct() {
        Map<String, List<String>> team = team(null, null, null, Map.of("read", new FeatureQuota(5L, QuotaCycle.MONTHLY)));
        // bought, but without an org quota: not a metered feature of the new product
        OrgProduct assignment = meteredAssignment(List.of("read", "search"), Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY)));

        TeamCarryOver.Choices choices = choices(team, true, true, assignment).orElseThrow();

        assertTrue(choices.featureQuotas().isEmpty());
    }

    @Test
    void aFeatureQuotaWithoutCycleTakesTheCycleOfTheOrgForIt() {
        Map<String, List<String>> team = new java.util.HashMap<>(team(null, null, null,
                Map.of("search", new FeatureQuota(50L, QuotaCycle.MONTHLY))));
        team.remove(TeamGrants.featureQuotaCycle(CATALOG, OLD, "search"));
        OrgProduct assignment = meteredAssignment(List.of("search"), Map.of("search", new FeatureQuota(200L, QuotaCycle.YEARLY)));

        TeamCarryOver.Choices choices = choices(team, true, true, assignment).orElseThrow();

        assertEquals(Map.of("search", new FeatureQuota(50L, QuotaCycle.YEARLY)), choices.featureQuotas());
    }

    @Test
    void meteredToSimpleDropsTheFeatureQuotas() {
        Map<String, List<String>> team = team(null, null, null, Map.of("search", new FeatureQuota(50L, QuotaCycle.MONTHLY)));

        TeamCarryOver.Choices choices = choices(team, true, false, simpleAssignment(List.of("search"), 10L, QuotaCycle.DAILY)).orElseThrow();

        assertNull(choices.quota());
        assertTrue(choices.featureQuotas().isEmpty());
    }

    @Test
    void aMeteredNewProductSkipsATeamWithNothingLeftToGive() {
        // listed "export", not bought for the new product
        assertEquals(Optional.empty(), choices(team(List.of("export"), null, null, Map.of()), false, true,
                meteredAssignment(List.of("search"), Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY)))));
        // listed with no feature at all
        assertEquals(Optional.empty(), choices(team(List.of(), null, null, Map.of()), false, true,
                meteredAssignment(List.of("search"), Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY)))));
    }

    @Test
    void aSimpleNewProductKeepsATeamWithNothingLeftAsListedWithNoFeature() {
        Optional<TeamCarryOver.Choices> choices = choices(team(List.of("export"), null, null, Map.of()), false, false,
                simpleAssignment(List.of("read"), 10L, QuotaCycle.DAILY));

        assertEquals(List.of(), choices.orElseThrow().features());
    }

    @Test
    void everyFeatureQuotaHasACycle() {
        Map<String, List<String>> team = team(null, null, null, Map.of(
                "search", new FeatureQuota(50L, QuotaCycle.MONTHLY), "dig", new FeatureQuota(5L, QuotaCycle.DAILY)));
        OrgProduct assignment = meteredAssignment(List.of("search", "dig"), Map.of(
                "search", new FeatureQuota(200L, QuotaCycle.DAILY), "dig", new FeatureQuota(100L, QuotaCycle.DAILY)));

        TeamCarryOver.Choices choices = choices(team, true, true, assignment).orElseThrow();

        choices.featureQuotas().values().forEach(quota -> assertNotNull(quota.cycle()));
    }

    private Optional<TeamCarryOver.Choices> choices(Map<String, List<String>> team, boolean fromMetered, boolean toMetered,
                                                    OrgProduct assignment) {
        return TeamCarryOver.choicesFor(team, CATALOG, OLD, fromMetered, toMetered, assignment, teamMapper);
    }

    /** A team giving the old product, written by the mapper that writes the real ones. */
    private Map<String, List<String>> team(List<String> listed, Long quota, QuotaCycle cycle, Map<String, FeatureQuota> featureQuotas) {
        return teamMapper.withChoices(Map.of(), CATALOG, OLD, listed, quota, cycle, featureQuotas);
    }

    private static OrgProduct simpleAssignment(List<String> bought, Long quota, QuotaCycle cycle) {
        return new OrgProduct(CATALOG, "billing-v2", "id", quota, cycle, QuotaLimit.HARD, bought, Map.of(), Map.of());
    }

    private static OrgProduct meteredAssignment(List<String> bought, Map<String, FeatureQuota> featureQuotas) {
        return new OrgProduct(CATALOG, "billing-v2", "id", null, null, null, bought, featureQuotas, Map.of());
    }
}
