package org.orgkeep.components.organisation.usergroup.team;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import org.keycloak.representations.idm.RoleRepresentation;
import org.orgkeep.api.model.CatalogRoles;
import org.orgkeep.api.model.FeatureQuota;
import org.orgkeep.api.model.OrgProduct;
import org.orgkeep.api.model.ParamDefinition;
import org.orgkeep.api.model.QuotaLimit;
import org.orgkeep.api.model.TeamGrants;
import org.orgkeep.components.catalog.product.ProductMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What a team carries for one product it gives: the role names and the derived attributes, computed from the choices
 * of the team, the assignment of the product and the shape of the product. Pure (no Keycloak): shared by
 * {@link TeamAlignment}, which writes the result, and by the realign of an organisation, which compares it with what
 * the groups hold, so that both always agree on what a team should carry.
 * <p>
 * For a team giving the product P of the catalog C:
 * <ul>
 *   <li>role names: P (simple product only: a metered product has no access role), and P:f for each feature f asked
 *       for (all if none listed) that the org bought;</li>
 *   <li>simple product, {@code C.P.quotas}: the pool of the org ("/"), plus the pool of the team ("/team") if it has a
 *       quota;</li>
 *   <li>metered product, {@code C.P.f.quotas} for each metered feature f given: the pool of the org, plus the pool of
 *       the team if it has a quota for this feature;</li>
 *   <li>{@code C.P.params}: the parameter values of the org.</li>
 * </ul>
 */
@ApplicationScoped
@RequiredArgsConstructor
public class TeamDerivation {
    private final TeamMapper teamMapper;
    private final ProductMapper productMapper;

    /**
     * What the catalog says about a product: its kind and its parameter schema.
     *
     * @param metered true if at least one feature is metered: no access role, quotas by feature
     */
    public record ProductShape(boolean metered, List<ParamDefinition> schema) { }

    /**
     * @param roles      names of the client roles of the catalog the team should hold for the product
     * @param attributes the derived attributes of the product (never an empty value), to put on the group of the team
     */
    public record Derived(Set<String> roles, Map<String, List<String>> attributes) { }

    /** @param catalogRoles every role of the catalog client, full representations */
    public ProductShape shape(List<RoleRepresentation> catalogRoles, String product) {
        List<ParamDefinition> schema = catalogRoles.stream()
                .filter(role -> product.equals(role.getName()) && productMapper.isProduct(role))
                .findFirst()
                .map(role -> productMapper.params(role.getAttributes()))
                .orElse(List.of());
        return new ProductShape(productMapper.isMetered(catalogRoles, product), schema);
    }

    /**
     * @param orgProduct     what the org negotiated
     * @param teamName       the name of the team, for its pool
     * @param teamAttributes the attributes of its group: its choices for the product are read from them
     */
    public Derived derive(OrgProduct orgProduct, ProductShape shape, String teamName, Map<String, List<String>> teamAttributes) {
        String catalog = orgProduct.catalog();
        String product = orgProduct.product();
        Map<String, List<String>> attributes = teamAttributes == null ? Map.of() : teamAttributes;
        List<String> given = teamMapper.givenFeatures(attributes, catalog, product, orgProduct.boughtFeatures());

        // A metered product has no access role: the API checks the feature a call needs
        Set<String> roles = new HashSet<>();
        if (!shape.metered()) {
            roles.add(product);
        }
        given.forEach(feature -> roles.add(CatalogRoles.feature(product, feature)));

        Map<String, List<String>> derived = new HashMap<>();
        Map<String, List<String>> quotas = shape.metered()
                ? featurePools(orgProduct, teamName, attributes, given)
                : productPools(orgProduct, teamName, attributes);
        quotas.forEach((attribute, pools) -> TeamMapper.putOrRemove(derived, attribute, pools));
        // a metered product whose features given are no longer bought gives nothing: no parameters either. The choices
        // stay, they take effect again if the org buys the features again
        String params = shape.metered() && given.isEmpty() ? null : TeamClaims.params(shape.schema(), orgProduct.params());
        if (params != null) {
            derived.put(CatalogRoles.paramsAttribute(catalog, product), List.of(params));
        }
        return new Derived(roles, derived);
    }

    /** Simple product, attribute → pools: the pool of the org, plus the pool of the team if it has a quota. */
    private Map<String, List<String>> productPools(OrgProduct orgProduct, String teamName, Map<String, List<String>> attributes) {
        String catalog = orgProduct.catalog();
        String product = orgProduct.product();
        List<String> pools = new ArrayList<>();
        if (orgProduct.quota() != null && orgProduct.cycle() != null) {
            pools.add(TeamClaims.pool(TeamGrants.ORG_POOL, orgProduct.quota(), orgProduct.limit(), orgProduct.cycle()));
        }
        Long teamQuota = teamMapper.quota(attributes, catalog, product);
        if (teamQuota != null) {
            // a quota of team without cycle (changed outside of Orgkeep) takes the cycle of the org
            var cycle = Optional.ofNullable(teamMapper.quotaCycle(attributes, catalog, product)).orElse(orgProduct.cycle());
            if (cycle != null) {
                pools.add(TeamClaims.pool(TeamGrants.teamPool(teamName), teamQuota, QuotaLimit.HARD, cycle));
            }
        }
        return Map.of(CatalogRoles.quotasAttribute(catalog, product), pools);
    }

    /**
     * Metered product, attribute → pools: for each metered feature the team gives, its own attribute with the pool of
     * the org, plus the pool of the team if it has a quota for this feature.
     */
    private Map<String, List<String>> featurePools(OrgProduct orgProduct, String teamName,
                                                   Map<String, List<String>> attributes, List<String> given) {
        Map<String, FeatureQuota> teamQuotas = teamMapper.featureQuotas(attributes, orgProduct.catalog(), orgProduct.product());
        Map<String, List<String>> quotas = new HashMap<>();
        given.forEach(feature -> {
            // the org quota only exists for a metered feature: a feature that is not metered has no pool at all
            FeatureQuota orgQuota = orgProduct.featureQuotas().get(feature);
            if (orgQuota == null) {
                return;
            }
            List<String> pools = new ArrayList<>();
            pools.add(TeamClaims.pool(TeamGrants.ORG_POOL, orgQuota.quota(), orgQuota.limit(), orgQuota.cycle()));
            FeatureQuota teamQuota = teamQuotas.get(feature);
            if (teamQuota != null) {
                // a quota of team without cycle (changed outside of Orgkeep) takes the cycle of the org
                var cycle = Optional.ofNullable(teamQuota.cycle()).orElse(orgQuota.cycle());
                pools.add(TeamClaims.pool(TeamGrants.teamPool(teamName), teamQuota.quota(), QuotaLimit.HARD, cycle));
            }
            quotas.put(CatalogRoles.featureQuotasAttribute(orgProduct.catalog(), orgProduct.product(), feature), pools);
        });
        return quotas;
    }
}
