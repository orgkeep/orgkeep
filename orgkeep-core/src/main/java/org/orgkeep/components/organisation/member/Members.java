package org.orgkeep.components.organisation.member;

import org.orgkeep.api.model.OrgClients;
import org.orgkeep.api.model.OrgGroups;
import org.orgkeep.api.model.OrgRole;
import org.orgkeep.components.organisation.serviceaccount.ServiceAccounts;
import org.orgkeep.repository.keycloak.KeycloakClients;
import org.orgkeep.repository.keycloak.KeycloakGroups;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import org.keycloak.representations.idm.OrganizationRepresentation;

/**
 * Small helpers shared by every service that manages members of an organisation: this package's own
 * (OrgMemberServiceImpl, OrgOwnerServiceImpl) and, since #40, the account id and suspension services, which live in
 * other packages and used to keep their own copy of the same two checks.
 */
public final class Members {
    private Members() {
    }

    /**
     * A member of the org who is a person: the service accounts are members of the Keycloak organisation too, and
     * every member endpoint answers as if they were not (404).
     */
    public static boolean isPerson(KeycloakOrgs orgs, ServiceAccounts serviceAccounts, String realm,
                                    OrganizationRepresentation org, String userId) {
        return orgs.isMember(realm, org.getId(), userId)
                && !serviceAccounts.isServiceAccountUser(realm, org.getName(), userId);
    }

    /** The highest role Orgkeep grants this single user: owner (direct role), admin (in the admin group), or user. */
    public static OrgRole roleOf(KeycloakClients clients, KeycloakGroups groups, String realm, String orgName, String userId) {
        boolean owner = clients.findUuid(realm, OrgClients.clientId(orgName))
                .map(clientUuid -> clients.directRolesOf(realm, clientUuid, userId).contains(OrgRole.ORG_OWNER.getRoleName()))
                .orElse(false);
        if (owner) {
            return OrgRole.ORG_OWNER;
        }
        boolean admin = groups.findId(realm, OrgGroups.admin(orgName))
                .map(adminGroupId -> groups.memberIds(realm, adminGroupId).contains(userId))
                .orElse(false);
        return admin ? OrgRole.ORG_ADMIN : OrgRole.ORG_USER;
    }
}
