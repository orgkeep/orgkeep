package org.orgkeep.components.organisation.usergroup.team;

import org.orgkeep.api.model.FeatureQuota;
import org.orgkeep.api.model.OrgProduct;
import org.orgkeep.api.model.QuotaCycle;
import org.orgkeep.components.catalog.CatalogSetup;
import org.orgkeep.components.catalog.product.ProductMapper;
import org.orgkeep.repository.keycloak.KeycloakClients;
import org.orgkeep.repository.keycloak.KeycloakGroups;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.orgkeep.util.LogSafe;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The teams of an org that give a product also give its new version: when a product that replaces another is first
 * assigned to an org that has the replaced one, the choices of each team giving the replaced product (features, quotas
 * of team) are copied for the new one, within what the org bought for it. The old product is left untouched. The
 * derived attributes and role mappings are written afterwards by {@link TeamAlignment}, as for any change.
 * <p>
 * Called by the assignment under the ORG exclusive lock: no team of the org is written meanwhile (the writes of a team
 * take ORG shared), so no lock of its own.
 */
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class TeamCarryOver {
    private final KeycloakGroups groups;
    private final KeycloakClients clients;
    private final CatalogSetup catalogSetup;
    private final ProductMapper productMapper;
    private final TeamMapper teamMapper;
    private final TeamAlignment teamAlignment;

    /**
     * Writes on every team of the org giving {@code from} the choices that it gets for {@code to}. A team that
     * {@code grantProduct} would refuse for {@code to} is skipped and logged.
     *
     * @param toAssignment the assignment of {@code to} to the org, as just written
     */
    public void carryOver(String realm, String org, String catalog, String from, String to, OrgProduct toAssignment) {
        List<RoleRepresentation> roles = clients.listRoles(realm, catalogSetup.get(realm, catalog).clientUuid());
        boolean fromMetered = productMapper.isMetered(roles, from);
        boolean toMetered = productMapper.isMetered(roles, to);

        List<String> carried = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (GroupRepresentation team : teamAlignment.teams(realm, org)) {
            Map<String, List<String>> attributes = team.getAttributes() == null ? Map.of() : team.getAttributes();
            if (!teamMapper.gives(attributes, catalog, from)) {
                continue;
            }
            Optional<Choices> choices = choicesFor(attributes, catalog, from, fromMetered, toMetered, toAssignment, teamMapper);
            if (choices.isEmpty()) {
                skipped.add(team.getName());
                continue;
            }
            Choices c = choices.get();
            groups.replaceAttributes(realm, team,
                    teamMapper.withChoices(attributes, catalog, to, c.features(), c.quota(), c.cycle(), c.featureQuotas()));
            carried.add(team.getName());
        }
        if (!carried.isEmpty()) {
            log.info("Teams of organisation '{}' carried over from '{}' to '{}' in catalog '{}' of realm '{}': {}",
                    LogSafe.of(org), LogSafe.of(from), LogSafe.of(to), LogSafe.of(catalog), LogSafe.of(realm),
                    LogSafe.of(carried));
        }
        if (!skipped.isEmpty()) {
            log.warn("Teams of organisation '{}' not carried over from '{}' to '{}' in catalog '{}' of realm '{}' "
                    + "(nothing left to give): {}", LogSafe.of(org), LogSafe.of(from), LogSafe.of(to),
                    LogSafe.of(catalog), LogSafe.of(realm), LogSafe.of(skipped));
        }
    }

    /**
     * What a team gives of the new product.
     *
     * @param features      null: every feature the org bought
     * @param quota         quota of team of a simple product, null if none
     * @param cycle         its cycle, never null when there is a quota
     * @param featureQuotas quotas of team of metered features, every one with a cycle
     */
    record Choices(List<String> features, Long quota, QuotaCycle cycle, Map<String, FeatureQuota> featureQuotas) { }

    /**
     * The choices of a team giving {@code from}, for the new product (pure: nothing is read or written).
     * <ul>
     *   <li>features: all stays all; listed ones are kept if the org bought them for the new product;</li>
     *   <li>quota of team: copied between two simple products, a missing cycle taking the one of the org;</li>
     *   <li>quotas of team per feature: copied between two metered products, for a feature still given that is a
     *       metered feature bought by the org, a missing cycle taking the one of the org for it;</li>
     *   <li>quotas across kinds are dropped.</li>
     * </ul>
     *
     * @return empty for a team to skip: a metered product needs at least one feature given
     */
    static Optional<Choices> choicesFor(Map<String, List<String>> teamAttributes, String catalog, String from,
                                        boolean fromMetered, boolean toMetered, OrgProduct toAssignment,
                                        TeamMapper teamMapper) {
        List<String> asked = teamMapper.askedFeatures(teamAttributes, catalog, from);
        List<String> features = asked == null ? null
                : asked.stream().filter(toAssignment.boughtFeatures()::contains).toList();
        if (toMetered && features != null && features.isEmpty()) {
            return Optional.empty();
        }

        Long quota = null;
        QuotaCycle cycle = null;
        Map<String, FeatureQuota> featureQuotas = new TreeMap<>();
        if (!fromMetered && !toMetered) {
            quota = teamMapper.quota(teamAttributes, catalog, from);
            if (quota != null) {
                QuotaCycle teamCycle = teamMapper.quotaCycle(teamAttributes, catalog, from);
                cycle = teamCycle != null ? teamCycle : toAssignment.cycle();
            }
        } else if (fromMetered && toMetered) {
            teamMapper.featureQuotas(teamAttributes, catalog, from).forEach((feature, featureQuota) -> {
                boolean given = features == null || features.contains(feature);
                FeatureQuota orgQuota = toAssignment.featureQuotas().get(feature);
                // the org quota of a feature exists only for a metered feature the org bought
                if (given && toAssignment.boughtFeatures().contains(feature) && orgQuota != null) {
                    QuotaCycle featureCycle = featureQuota.cycle() != null ? featureQuota.cycle() : orgQuota.cycle();
                    featureQuotas.put(feature, new FeatureQuota(featureQuota.quota(), featureCycle));
                }
            });
        }
        return Optional.of(new Choices(features, quota, cycle, featureQuotas));
    }
}
