package org.orgkeep.api.model;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Plain unit test: the name of the manager role is part of the 1.0 format. */
class TeamManagerRolesTest {

    @Test
    void theRoleOfATeamHasThePrefixAndTheTeamName() {
        assertEquals("team-manager:ops", TeamManagerRoles.roleName("ops"));
    }

    @Test
    void theTeamIsReadBackFromTheRoleName() {
        assertEquals(Optional.of("ops"), TeamManagerRoles.teamOf("team-manager:ops"));
    }

    @Test
    void otherRolesAreNotManagerRoles() {
        assertEquals(Optional.empty(), TeamManagerRoles.teamOf("org-admin"));
        assertEquals(Optional.empty(), TeamManagerRoles.teamOf("team-manager:"));
        assertEquals(Optional.empty(), TeamManagerRoles.teamOf(null));
    }
}
