package org.orgkeep.components.organisation.usergroup.team;

import org.orgkeep.api.model.CatalogRoles;
import org.orgkeep.api.model.OrgGroups;
import org.orgkeep.api.model.OrgProduct;
import org.orgkeep.api.model.TeamGrants;
import org.orgkeep.components.catalog.CatalogSetup;
import org.orgkeep.components.catalog.product.ProductMapper;
import org.orgkeep.repository.keycloak.KeycloakClients;
import org.orgkeep.repository.keycloak.KeycloakGroups;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Writes on the groups of the teams what their choices give, given what the org bought (the native engine: nothing is
 * computed when a token is issued). For a team giving a product P of the catalog C:
 * <ul>
 *   <li>role mappings of the catalog client: P (simple product only: a metered product has no access role), and P:f
 *       for each feature f asked for (all if none listed) that the org bought;</li>
 *   <li>simple product, {@code C.P.quotas}: the pool of the org ("/"), plus the pool of the team ("/team") if it has a
 *       quota;</li>
 *   <li>metered product, {@code C.P.f.quotas} for each metered feature f given: the pool of the org, plus the pool of
 *       the team if it has a quota for this feature;</li>
 *   <li>{@code C.P.params}: the parameter values of the org.</li>
 * </ul>
 * Called directly, not through the event bus, by the services that change a team or an assignment: the next token is
 * right as soon as the call answers, and a failure reaches the caller.
 */
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class TeamAlignment {
    private final KeycloakClients clients;
    private final KeycloakGroups groups;
    private final CatalogSetup catalogSetup;
    private final ProductMapper productMapper;
    private final TeamMapper teamMapper;
    private final TeamDerivation derivation;

    /**
     * Realigns every team of the org giving the product with its assignment (quota, bought features, parameters).
     * A product no longer assigned is taken away from them.
     */
    public void align(String realm, String orgName, String catalog, String product) {
        alignTeams(realm, orgName, catalog, product, teams(realm, orgName).stream()
                .filter(team -> teamMapper.gives(attributes(team), catalog, product))
                .toList());
    }

    /**
     * Realigns one team only, given its representation (attributes included) rather than reading it again: for the
     * caller holding the lock of that team and not the whole org (ORG shared + TEAM exclusive), typically with the
     * representation it just wrote under that lock. It must be fresh (read under the lock, not stale): the other
     * teams are written by other callers and must not be touched from a snapshot. Nothing happens if the team does
     * not give the product.
     */
    public void alignTeam(String realm, String orgName, String catalog, String product, GroupRepresentation team) {
        if (teamMapper.gives(attributes(team), catalog, product)) {
            alignTeams(realm, orgName, catalog, product, List.of(team));
        }
    }

    private void alignTeams(String realm, String orgName, String catalog, String product, List<GroupRepresentation> teams) {
        if (teams.isEmpty()) {
            return;
        }
        CatalogSetup.Ids ids = catalogSetup.get(realm, catalog);
        Optional<GroupRepresentation> assignment = groups.find(realm, OrgGroups.assignment(orgName, catalog, product));
        if (assignment.isEmpty()) {
            teams.forEach(team -> clear(realm, ids.clientUuid(), team, catalog, product));
            return;
        }

        OrgProduct orgProduct = productMapper.toOrgProduct(catalog, assignment.get());
        // one call for every role of the catalog: the representations to grant, and the shape of the product
        List<RoleRepresentation> catalogRoles = clients.listRoles(realm, ids.clientUuid());
        TeamDerivation.ProductShape shape = derivation.shape(catalogRoles, product);
        teams.forEach(team -> apply(realm, ids.clientUuid(), catalogRoles, shape, orgProduct, team));
        log.info("{} team(s) of organisation '{}' realigned on product '{}' of catalog '{}' in realm '{}'",
                teams.size(), orgName, product, catalog, realm);
    }

    /** Every team of the org loses the product: role mappings, choices and derived attributes. */
    public void revoke(String realm, String orgName, String catalog, String product) {
        List<GroupRepresentation> teams = teams(realm, orgName).stream()
                .filter(team -> teamMapper.gives(attributes(team), catalog, product)
                        || attributes(team).keySet().stream().anyMatch(a -> CatalogRoles.isClaimOf(a, catalog, product)))
                .toList();
        if (teams.isEmpty()) {
            return;
        }
        String clientUuid = catalogSetup.get(realm, catalog).clientUuid();
        teams.forEach(team -> clear(realm, clientUuid, team, catalog, product));
    }

    /** The team loses the product: role mappings, choices and derived attributes. */
    public void clear(String realm, String clientUuid, GroupRepresentation team, String catalog, String product) {
        clients.revokeFromGroup(realm, clientUuid, team.getId(), clients.rolesOfGroup(realm, clientUuid, team.getId()).stream()
                .filter(role -> isOfProduct(role.getName(), product))
                .toList());
        Map<String, List<String>> attributes = attributes(team);
        Map<String, List<String>> updated = teamMapper.withoutProduct(attributes, catalog, product);
        if (!updated.equals(attributes)) {
            groups.replaceAttributes(realm, team, updated);
        }
    }

    /** Every team of the org loses the catalog roles of the catalog. */
    public void revokeCatalogRoles(String realm, String orgName, String catalog) {
        List<GroupRepresentation> teams = teams(realm, orgName);
        if (teams.isEmpty()) {
            return;
        }
        String clientUuid = catalogSetup.get(realm, catalog).clientUuid();
        Set<String> catalogRoles = new HashSet<>();
        clients.listRoles(realm, clientUuid).stream()
                .filter(role -> CatalogRoles.TYPE_CATALOG_ROLE.equals(CatalogRoles.typeOf(role.getAttributes())))
                .forEach(role -> catalogRoles.add(role.getName()));
        teams.forEach(team -> clients.revokeFromGroup(realm, clientUuid, team.getId(),
                clients.rolesOfGroup(realm, clientUuid, team.getId()).stream()
                        .filter(role -> catalogRoles.contains(role.getName()))
                        .toList()));
        log.info("Catalog roles of catalog '{}' revoked from the teams of organisation '{}' in realm '{}'",
                catalog, orgName, realm);
    }

    /** The teams of every org lose the catalog role. The users holding it directly keep it. */
    public void revokeCatalogRoleFromTeams(String realm, String catalog, String role) {
        String clientUuid = catalogSetup.get(realm, catalog).clientUuid();
        List<GroupRepresentation> teams = clients.listGroupsWithRole(realm, clientUuid, role).stream()
                .filter(group -> OrgGroups.isUserGroup(group.getPath()))
                .toList();
        teams.forEach(team -> clients.revokeFromGroup(realm, clientUuid, team.getId(), role));
        log.info("Catalog role '{}' of catalog '{}' revoked from {} team(s) in realm '{}'", role, catalog, teams.size(), realm);
    }

    /** The teams of the org that listed a deleted feature of a product, or had a quota for it, forget it. */
    public void forgetFeature(String realm, String orgName, String catalog, String product, String feature) {
        String featuresAttribute = TeamGrants.features(catalog, product);
        for (GroupRepresentation team : teams(realm, orgName)) {
            Map<String, List<String>> attributes = attributes(team);
            Map<String, List<String>> updated = new HashMap<>(attributes);
            List<String> features = new ArrayList<>(attributes.getOrDefault(featuresAttribute, List.of()));
            if (features.remove(feature)) {
                TeamMapper.putOrRemove(updated, featuresAttribute, features);
            }
            TeamMapper.removeFeatureQuota(updated, catalog, product, feature);
            updated.remove(CatalogRoles.featureQuotasAttribute(catalog, product, feature));
            if (!updated.equals(attributes)) {
                groups.replaceAttributes(realm, team, updated);
            }
        }
    }

    /** True if the org has at least one product assigned in the catalog. */
    public boolean hasAssignment(String realm, String orgName, String catalog) {
        return groups.findId(realm, OrgGroups.catalog(orgName, catalog))
                .map(catalogGroupId -> !groups.children(realm, catalogGroupId).isEmpty())
                .orElse(false);
    }

    /** The groups /{org}/user-groups/*, attributes included. None for an org created outside of Orgkeep. */
    public List<GroupRepresentation> teams(String realm, String orgName) {
        return groups.findId(realm, OrgGroups.userGroups(orgName))
                .map(userGroupsId -> groups.children(realm, userGroupsId))
                .orElse(List.of());
    }

    private void apply(String realm, String clientUuid, List<RoleRepresentation> catalogRoles,
                       TeamDerivation.ProductShape shape, OrgProduct orgProduct, GroupRepresentation team) {
        String catalog = orgProduct.catalog();
        String product = orgProduct.product();
        Map<String, List<String>> attributes = attributes(team);
        TeamDerivation.Derived derived = derivation.derive(orgProduct, shape, team.getName(), attributes);

        // role mappings: only those of this product are touched
        Set<String> wanted = derived.roles();
        List<RoleRepresentation> current = clients.rolesOfGroup(realm, clientUuid, team.getId()).stream()
                .filter(role -> isOfProduct(role.getName(), product))
                .toList();
        Set<String> currentNames = new HashSet<>();
        current.forEach(role -> currentNames.add(role.getName()));
        clients.revokeFromGroup(realm, clientUuid, team.getId(), current.stream()
                .filter(role -> !wanted.contains(role.getName()))
                .toList());
        clients.grantToGroup(realm, clientUuid, team.getId(), catalogRoles.stream()
                .filter(role -> wanted.contains(role.getName()) && !currentNames.contains(role.getName()))
                .toList());

        // attributes read by the mappers of the product, written again from scratch: a feature no longer given loses
        // its pools
        Map<String, List<String>> updated = new HashMap<>(attributes);
        updated.keySet().removeIf(attribute -> CatalogRoles.isClaimOf(attribute, catalog, product));
        updated.putAll(derived.attributes());
        if (!updated.equals(attributes)) {
            groups.replaceAttributes(realm, team, updated);
        }
    }

    /** The product itself, or one of its features ("shop-repository:search"). */
    private static boolean isOfProduct(String roleName, String product) {
        return roleName.equals(product) || roleName.startsWith(product + CatalogRoles.SEPARATOR);
    }

    private static Map<String, List<String>> attributes(GroupRepresentation group) {
        return group.getAttributes() == null ? Map.of() : group.getAttributes();
    }
}
