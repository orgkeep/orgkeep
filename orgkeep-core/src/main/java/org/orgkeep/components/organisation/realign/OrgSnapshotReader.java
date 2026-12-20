package org.orgkeep.components.organisation.realign;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import org.keycloak.representations.idm.GroupRepresentation;
import org.orgkeep.api.exceptions.CatalogNotFoundException;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.model.OrgClients;
import org.orgkeep.api.model.OrgGroups;
import org.orgkeep.api.model.OrgRole;
import org.orgkeep.components.catalog.CatalogSetup;
import org.orgkeep.components.catalog.product.ProductMapper;
import org.orgkeep.components.organisation.realign.OrgSnapshot.Assignment;
import org.orgkeep.components.organisation.realign.OrgSnapshot.CatalogGroup;
import org.orgkeep.components.organisation.realign.OrgSnapshot.CatalogInfo;
import org.orgkeep.components.organisation.realign.OrgSnapshot.GroupState;
import org.orgkeep.components.organisation.realign.OrgSnapshot.MappedRole;
import org.orgkeep.components.organisation.realign.OrgSnapshot.TeamState;
import org.orgkeep.repository.keycloak.KeycloakClients;
import org.orgkeep.repository.keycloak.KeycloakGroups;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Reads an organisation into an {@link OrgSnapshot}: one role-mappings call per group, one role list per catalog the
 * org has a product in. Paths are rebuilt from the names (OrgGroups), not read from Keycloak.
 */
@ApplicationScoped
@RequiredArgsConstructor
public class OrgSnapshotReader {
    private final KeycloakGroups groups;
    private final KeycloakClients clients;
    private final CatalogSetup catalogSetup;
    private final ProductMapper productMapper;

    /** @throws OrgNotFoundException if the org has no root group */
    public OrgSnapshot read(String realm, String org) {
        GroupRepresentation rootGroup = groups.find(realm, OrgGroups.root(org))
                .orElseThrow(() -> new OrgNotFoundException(realm, org));
        GroupState root = state(realm, rootGroup, OrgGroups.root(org));

        GroupState userGroups = null;
        List<TeamState> teams = new ArrayList<>();
        var userGroupsGroup = groups.find(realm, OrgGroups.userGroups(org));
        if (userGroupsGroup.isPresent()) {
            userGroups = state(realm, userGroupsGroup.get(), OrgGroups.userGroups(org));
            for (GroupRepresentation team : groups.children(realm, userGroupsGroup.get().getId())) {
                List<String> subgroups = groups.children(realm, team.getId()).stream()
                        .map(child -> OrgGroups.userGroup(org, team.getName()) + "/" + child.getName())
                        .toList();
                teams.add(new TeamState(state(realm, team, OrgGroups.userGroup(org, team.getName())), subgroups));
            }
        }

        GroupState catalogs = null;
        List<CatalogGroup> catalogGroups = new ArrayList<>();
        Map<String, CatalogInfo> catalogInfos = new HashMap<>();
        Set<String> unreadableCatalogs = new TreeSet<>();
        var catalogsGroup = groups.find(realm, OrgGroups.catalogs(org));
        if (catalogsGroup.isPresent()) {
            catalogs = state(realm, catalogsGroup.get(), OrgGroups.catalogs(org));
            for (GroupRepresentation catalogGroup : groups.children(realm, catalogsGroup.get().getId())) {
                String catalog = catalogGroup.getName();
                List<Assignment> assignments = new ArrayList<>();
                for (GroupRepresentation product : groups.children(realm, catalogGroup.getId())) {
                    assignments.add(new Assignment(
                            state(realm, product, OrgGroups.assignment(org, catalog, product.getName())),
                            productMapper.toOrgProduct(catalog, product)));
                }
                catalogGroups.add(new CatalogGroup(state(realm, catalogGroup, OrgGroups.catalog(org, catalog)),
                        catalog, assignments));
                if (!assignments.isEmpty()) {
                    catalogInfo(realm, catalog).ifPresentOrElse(info -> catalogInfos.put(catalog, info),
                            () -> unreadableCatalogs.add(catalog));
                }
            }
        }
        GroupState serviceAccounts = groups.find(realm, OrgGroups.serviceAccounts(org))
                .map(group -> state(realm, group, OrgGroups.serviceAccounts(org))).orElse(null);
        GroupState owners = groups.find(realm, OrgGroups.owners(org))
                .map(group -> state(realm, group, OrgGroups.owners(org))).orElse(null);
        return new OrgSnapshot(org, root, userGroups, catalogs, serviceAccounts, owners, catalogGroups, teams, catalogInfos,
                orgRoles(realm, org), unreadableCatalogs);
    }

    private GroupState state(String realm, GroupRepresentation group, String path) {
        var mappings = groups.roleMappings(realm, group.getId());
        List<MappedRole> roles = new ArrayList<>();
        mappings.realm().forEach(role -> roles.add(new MappedRole(null, null, role.getId(), role.getName())));
        mappings.clients().forEach(client -> client.roles()
                .forEach(role -> roles.add(MappedRole.ofClient(client.clientId(), client.clientUuid(), role))));
        return new GroupState(group.getId(), path, group.getName(), group.getAttributes(), roles);
    }

    /** Empty if the catalog cannot be read: what depends on it is then left as it is (see {@link OrgSnapshot}). */
    private Optional<CatalogInfo> catalogInfo(String realm, String catalog) {
        try {
            CatalogSetup.Ids ids = catalogSetup.get(realm, catalog);
            return Optional.of(new CatalogInfo(catalog, ids.clientUuid(), clients.listRoles(realm, ids.clientUuid())));
        } catch (CatalogNotFoundException e) {
            return Optional.empty();
        }
    }

    /** The roles org-admin and org-user of the client of the org, by name. Empty for an org without its client. */
    private Map<String, MappedRole> orgRoles(String realm, String org) {
        String clientId = OrgClients.clientId(org);
        Map<String, MappedRole> roles = new HashMap<>();
        clients.findUuid(realm, clientId).ifPresent(clientUuid -> {
            for (OrgRole orgRole : List.of(OrgRole.ORG_ADMIN, OrgRole.ORG_USER)) {
                clients.findRole(realm, clientUuid, orgRole.getRoleName())
                        .ifPresent(role -> roles.put(orgRole.getRoleName(), MappedRole.ofClient(clientId, clientUuid, role)));
            }
        });
        return roles;
    }
}
