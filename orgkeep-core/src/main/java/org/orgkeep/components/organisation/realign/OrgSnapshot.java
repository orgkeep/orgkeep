package org.orgkeep.components.organisation.realign;

import org.keycloak.representations.idm.RoleRepresentation;
import org.orgkeep.api.model.OrgProduct;
import org.orgkeep.api.model.RoleRef;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Everything the {@link RealignPlanner} needs about an organisation, read once: its groups with their attributes and
 * role mappings, its assignments, and the roles of the catalogs it has products in. No Keycloak call is made after
 * this.
 *
 * @param root          /{org}
 * @param userGroups    /{org}/user-groups, null if missing (an org created outside of Orgkeep)
 * @param catalogs      /{org}/catalogs, null if missing
 * @param serviceAccounts /{org}/service-accounts, null if missing
 * @param owners        /{org}/owners, null if missing
 * @param catalogGroups /{org}/catalogs/{c}, by catalog name
 * @param teams         the children of /{org}/user-groups, admin and users included
 * @param catalogInfos  by catalog name, the catalogs the org has at least one assignment in
 * @param orgRoles      by role name, the roles org-admin and org-user of the client org-{org} (empty if it is missing)
 * @param unreadableCatalogs the catalogs the org has an assignment in and that could not be read (missing client scope,
 *                      lost marker...): they have no entry in {@code catalogInfos} and the planner leaves what depends on them as it is
 */
public record OrgSnapshot(
        String org,
        GroupState root,
        GroupState userGroups,
        GroupState catalogs,
        GroupState serviceAccounts,
        GroupState owners,
        List<CatalogGroup> catalogGroups,
        List<TeamState> teams,
        Map<String, CatalogInfo> catalogInfos,
        Map<String, MappedRole> orgRoles,
        Set<String> unreadableCatalogs) {

    /** A snapshot where every catalog is readable. */
    public OrgSnapshot(String org, GroupState root, GroupState userGroups, GroupState catalogs,
                       GroupState serviceAccounts, GroupState owners, List<CatalogGroup> catalogGroups,
                       List<TeamState> teams, Map<String, CatalogInfo> catalogInfos, Map<String, MappedRole> orgRoles) {
        this(org, root, userGroups, catalogs, serviceAccounts, owners, catalogGroups, teams, catalogInfos, orgRoles, Set.of());
    }

    /**
     * A role mapped to a group, with what is needed to grant or revoke it.
     *
     * @param clientId   null for a realm role
     * @param clientUuid null for a realm role
     */
    public record MappedRole(String clientId, String clientUuid, String id, String name) {
        public static MappedRole ofClient(String clientId, String clientUuid, RoleRepresentation role) {
            return new MappedRole(clientId, clientUuid, role.getId(), role.getName());
        }

        public RoleRef ref() {
            return new RoleRef(clientId, name);
        }

        /** The same role, whatever the data around it. */
        public boolean same(MappedRole other) {
            return Objects.equals(clientId, other.clientId) && name.equals(other.name);
        }
    }

    public record GroupState(String id, String path, String name, Map<String, List<String>> attributes,
                             List<MappedRole> roles) { }

    /** @param subgroupPaths the direct children, which Orgkeep never creates under a team */
    public record TeamState(GroupState group, List<String> subgroupPaths) { }

    public record CatalogGroup(GroupState group, String catalog, List<Assignment> assignments) { }

    public record Assignment(GroupState group, OrgProduct product) { }

    /** @param roles every role of the catalog client, full representations */
    public record CatalogInfo(String clientId, String clientUuid, List<RoleRepresentation> roles) { }
}
