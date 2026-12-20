package org.orgkeep.api.model;

public enum RealignWarningCode {
    /** A group created under a team outside of Orgkeep: its members get the rights of the team. Never deleted. */
    SUBGROUP,
    /** Keycloak refused to remove this role (an admin role the Orgkeep service account does not hold). Applied report only. */
    ROLE_NOT_REMOVABLE,
    /**
     * The org has a product in this catalog and the catalog cannot be read (its client scope is missing, for example):
     * the roles of the teams from this catalog and the attributes derived from it are left as they are. The path is the
     * catalog group of the org.
     */
    CATALOG_UNREADABLE
}
