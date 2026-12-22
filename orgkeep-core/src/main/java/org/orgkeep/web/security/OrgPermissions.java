package org.orgkeep.web.security;

import org.orgkeep.api.model.OrgRole;
import org.orgkeep.api.model.OrgGroups;
import org.orgkeep.api.model.RealmRole;
import org.orgkeep.api.model.TeamManagerRoles;
import io.quarkus.security.PermissionChecker;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Permissions that depend on the organisation of the request, used with
 * {@code @PermissionsAllowed(OrgPermissions.ADMINISTER_ORG)}.
 * <p>
 * Quarkus passes the endpoint parameter with the same name ("org") to the checker:
 * the counterpart of a Spring {@code @PreAuthorize("@orgPermissions.canAdminister(#org)")}.
 */
@ApplicationScoped
public class OrgPermissions {
    public static final String ADMINISTER_ORG = "administer-org";
    public static final String MANAGE_TEAM = "manage-team";

    /**
     * Org admins (and owners, org-owner includes org-admin) of this org, and the realm owner.
     * <p>
     * Public, not package-private: Quarkus calls it from a class it generates at build time. When the core is
     * embedded as a jar (orgkeep-dashboard), that class and this one are not in the same class loader, and a
     * package-private checker silently denies every request (403, nothing logged).
     */
    @PermissionChecker(ADMINISTER_ORG)
    public boolean canAdminister(SecurityIdentity identity, String org) {
        return identity.hasRole(RealmRole.REALM_OWNER.getRoleName())
                || identity.hasRole(OrgRoles.qualified(org, OrgRole.ORG_ADMIN));
    }

    /**
     * Who may read a team and change its members: whoever administers the org (see {@link #canAdminister}), and the
     * managers of this team, who hold {@code org-<org>:team-manager:<group>}. The role is qualified with the org of
     * the path, so a manager of the same team name in another org, or of another team, is refused.
     * <p>
     * Quarkus matches the endpoint parameters "org" and "group" by name. Public for the same class loader reason
     * as {@link #canAdminister}. Reads the identity only: no Keycloak call.
     */
    @PermissionChecker(MANAGE_TEAM)
    public boolean canManageTeam(SecurityIdentity identity, String org, String group) {
        if (canAdminister(identity, org)) {
            return true;
        }
        // the predefined teams have no manager: a manager role on them (never created by Orgkeep) grants nothing
        return !OrgGroups.isPredefined(group)
                && identity.hasRole(OrgRoles.qualified(org, TeamManagerRoles.roleName(group)));
    }
}
