package org.orgkeep.api.model;

import java.util.Optional;

/**
 * Naming of the role that marks a manager of a team: a client role of the org client, one per team, e.g.
 * "team-manager:ops" on "org-acme". It is mapped directly on the user, never on a group, and has no composite.
 * <p>
 * A team name is a slug (no ":"), so the name never collides with org-owner, org-admin or org-user.
 */
public final class TeamManagerRoles {
    public static final String PREFIX = "team-manager:";

    private TeamManagerRoles() {
    }

    /** The role of the managers of the team, e.g. "team-manager:ops". */
    public static String roleName(String team) {
        return PREFIX + team;
    }

    /** The team a manager role is about, empty if the name is not a manager role. */
    public static Optional<String> teamOf(String roleName) {
        if (roleName == null || !roleName.startsWith(PREFIX) || roleName.length() == PREFIX.length()) {
            return Optional.empty();
        }
        return Optional.of(roleName.substring(PREFIX.length()));
    }
}
