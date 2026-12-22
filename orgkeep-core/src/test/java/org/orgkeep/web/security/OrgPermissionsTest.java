package org.orgkeep.web.security;

import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.security.runtime.QuarkusPrincipal;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Plain unit test (no @QuarkusTest): the permission checkers only read the SecurityIdentity, so identities are built
 * by hand with the roles a token would give them. Keycloak puts the effective roles in a token (org-owner includes
 * org-admin), so an owner is built with both, as in the other tests.
 */
class OrgPermissionsTest {
    private final OrgPermissions permissions = new OrgPermissions();

    private static SecurityIdentity identity(String... roles) {
        return QuarkusSecurityIdentity.builder().setPrincipal(new QuarkusPrincipal("someone")).addRoles(java.util.Set.of(roles)).build();
    }

    @Test
    void realmOwnerManagesAnyTeam() {
        assertTrue(permissions.canManageTeam(identity("realm-owner"), "acme", "ops"));
    }

    @Test
    void orgAdminAndOwnerOfTheOrgManageAnyTeamOfIt() {
        assertTrue(permissions.canManageTeam(identity("org-acme:org-admin"), "acme", "ops"));
        assertTrue(permissions.canManageTeam(identity("org-acme:org-owner", "org-acme:org-admin"), "acme", "sales"));
    }

    @Test
    void theManagerOfATeamManagesThatTeam() {
        assertTrue(permissions.canManageTeam(identity("org-acme:org-user", "org-acme:team-manager:ops"), "acme", "ops"));
    }

    @Test
    void theManagerOfATeamDoesNotManageAnotherTeamOfTheOrg() {
        assertFalse(permissions.canManageTeam(identity("org-acme:team-manager:ops"), "acme", "sales"));
    }

    // the role is qualified with the org of the path: the same team name in another org is another team
    @Test
    void theManagerOfATeamDoesNotManageTheSameTeamNameInAnotherOrg() {
        assertFalse(permissions.canManageTeam(identity("org-acme:team-manager:ops"), "globex", "ops"));
    }

    @Test
    void anOrgUserAloneManagesNothing() {
        assertFalse(permissions.canManageTeam(identity("org-acme:org-user"), "acme", "ops"));
    }

    @Test
    void anAdminOfAnotherOrgManagesNothing() {
        assertFalse(permissions.canManageTeam(identity("org-globex:org-admin"), "acme", "ops"));
    }

    // such a role is never created by Orgkeep: refused anyway, a manager of admin would be an escalation
    @Test
    void aManagerRoleOnAPredefinedTeamGrantsNothing() {
        assertFalse(permissions.canManageTeam(identity("org-acme:team-manager:admin"), "acme", "admin"));
        assertFalse(permissions.canManageTeam(identity("org-acme:team-manager:users"), "acme", "users"));
    }
}
