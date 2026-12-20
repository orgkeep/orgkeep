package org.orgkeep.components.organisation.usergroup.team;

import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.RoleRepresentation;
import org.orgkeep.api.model.CatalogRoles;
import org.orgkeep.api.model.FeatureQuota;
import org.orgkeep.api.model.OrgProduct;
import org.orgkeep.api.model.ParamDefinition;
import org.orgkeep.api.model.ParamType;
import org.orgkeep.api.model.QuotaCycle;
import org.orgkeep.api.model.QuotaLimit;
import org.orgkeep.components.catalog.product.ProductMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The pure derivation shared by TeamAlignment and the realign, without Keycloak. */
class TeamDerivationTest {
    private static final String ORG_POOL = "{\"pool\":\"/\",\"quota\":1000,\"cycle\":\"monthly\"}";

    private final TeamMapper teamMapper = new TeamMapper() { };
    private final ProductMapper productMapper = new ProductMapper() { };
    private final TeamDerivation derivation = new TeamDerivation(teamMapper, productMapper);

    @Test
    void simpleProductGivesTheProductAndTheBoughtFeatures() {
        var shape = derivation.shape(shopRoles(), "shop");
        assertFalse(shape.metered());

        var derived = derivation.derive(shopProduct(null), shape, "ops", Map.of("grant:prod:shop", List.of("all")));

        assertEquals(Set.of("shop", "shop:search"), derived.roles());
        assertEquals(List.of(ORG_POOL), derived.attributes().get("prod.shop.quotas"));
        assertEquals("{\"region\":\"eu\"}", derived.attributes().get("prod.shop.params").get(0));
    }

    @Test
    void listedFeaturesNarrowWhatIsGiven() {
        var shape = derivation.shape(shopRoles(), "shop");
        Map<String, List<String>> choices = Map.of("grant:prod:shop", List.of("listed"));

        var derived = derivation.derive(shopProduct(null), shape, "ops", choices);

        assertEquals(Set.of("shop"), derived.roles());
    }

    @Test
    void aTeamQuotaAddsItsPoolAndWithoutCycleTakesTheOneOfTheOrg() {
        var shape = derivation.shape(shopRoles(), "shop");
        Map<String, List<String>> choices = Map.of("grant:prod:shop", List.of("all"), "grant:prod:shop:quota", List.of("300"));

        var derived = derivation.derive(shopProduct(null), shape, "ops", choices);

        assertEquals(List.of(ORG_POOL, "{\"pool\":\"/ops\",\"quota\":300,\"cycle\":\"monthly\"}"),
                derived.attributes().get("prod.shop.quotas"));
    }

    @Test
    void aSoftOrgPoolIsMarkedSoft() {
        var shape = derivation.shape(shopRoles(), "shop");
        OrgProduct soft = new OrgProduct("prod", "shop", "id", 1000L, QuotaCycle.MONTHLY, QuotaLimit.SOFT,
                List.of("search"), Map.of(), Map.of());

        var derived = derivation.derive(soft, shape, "ops", Map.of("grant:prod:shop", List.of("all")));

        assertEquals(List.of("{\"pool\":\"/\",\"quota\":1000,\"limit\":\"soft\",\"cycle\":\"monthly\"}"),
                derived.attributes().get("prod.shop.quotas"));
    }

    @Test
    void meteredProductHasNoAccessRoleAndOnePoolPerFeature() {
        var shape = derivation.shape(billingRoles(), "billing");
        assertTrue(shape.metered());
        OrgProduct product = new OrgProduct("prod", "billing", "id", null, null, null, List.of("search", "dig"),
                Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY)), Map.of());
        Map<String, List<String>> choices = new HashMap<>();
        choices.put("grant:prod:billing", List.of("all"));
        choices.put("grant:prod:billing:quota:search", List.of("50"));
        choices.put("grant:prod:billing:quota-cycle:search", List.of("daily"));

        var derived = derivation.derive(product, shape, "ops", choices);

        assertEquals(Set.of("billing:search", "billing:dig"), derived.roles());
        assertEquals(List.of("{\"pool\":\"/\",\"quota\":200,\"cycle\":\"daily\"}",
                        "{\"pool\":\"/ops\",\"quota\":50,\"cycle\":\"daily\"}"),
                derived.attributes().get("prod.billing.search.quotas"));
        // dig is not metered: no pool at all
        assertFalse(derived.attributes().containsKey("prod.billing.dig.quotas"));
    }

    @Test
    void meteredProductWithNothingGivenCarriesNothing() {
        var shape = derivation.shape(billingRoles(), "billing");
        OrgProduct product = new OrgProduct("prod", "billing", "id", null, null, null, List.of("search"),
                Map.of("search", new FeatureQuota(200L, QuotaCycle.DAILY)), Map.of("region", "eu"));

        var derived = derivation.derive(product, shape, "ops",
                Map.of("grant:prod:billing", List.of("listed"), "grant:prod:billing:features", List.of("dig")));

        assertTrue(derived.roles().isEmpty());
        assertTrue(derived.attributes().isEmpty());
    }

    private OrgProduct shopProduct(Long quota) {
        return new OrgProduct("prod", "shop", "id", 1000L, QuotaCycle.MONTHLY, QuotaLimit.HARD, List.of("search"),
                Map.of(), Map.of("region", "eu"));
    }

    private static List<RoleRepresentation> shopRoles() {
        RoleRepresentation product = role("shop", CatalogRoles.TYPE_PRODUCT, null, false);
        product.getAttributes().put("param.region.type", List.of(ParamType.ENUM.name().toLowerCase()));
        product.getAttributes().put("param.region.values", List.of("eu", "us"));
        return List.of(product, role("shop:search", CatalogRoles.TYPE_FEATURE, "shop", false),
                role("shop:dig", CatalogRoles.TYPE_FEATURE, "shop", false));
    }

    private static List<RoleRepresentation> billingRoles() {
        return List.of(role("billing", CatalogRoles.TYPE_PRODUCT, null, false),
                role("billing:search", CatalogRoles.TYPE_FEATURE, "billing", true),
                role("billing:dig", CatalogRoles.TYPE_FEATURE, "billing", false));
    }

    private static RoleRepresentation role(String name, String type, String product, boolean metered) {
        RoleRepresentation role = new RoleRepresentation();
        role.setName(name);
        Map<String, List<String>> attributes = new HashMap<>();
        attributes.put(CatalogRoles.TYPE, List.of(type));
        if (product != null) {
            attributes.put(CatalogRoles.PRODUCT, List.of(product));
            attributes.put(CatalogRoles.METERED, List.of(String.valueOf(metered)));
        }
        role.setAttributes(attributes);
        return role;
    }
}
