package org.orgkeep.api.model;

import java.util.List;
import java.util.Set;

/**
 * A group of members of an organisation, under /{org}/user-groups. A team: it gives products of the org and catalog
 * roles to its members.
 *
 * @param id           Keycloak group id
 * @param predefined   true for the groups created with the organisation (admin, users): they cannot be deleted
 * @param memberIds    Keycloak ids of the direct members who are people (not the service accounts)
 * @param serviceAccounts names of the service accounts of the org that are direct members, sorted
 * @param managerIds   Keycloak ids of the users who manage the team (hold its manager role directly); empty for
 *                     admin and users, or when nobody was ever named
 * @param products     products given by the group, sorted by catalog then product
 * @param catalogRoles catalog roles given by the group, sorted by catalog then role
 */
public record UserGroup(
    String id,
    String name,
    boolean predefined,
    Set<String> memberIds,
    List<String> serviceAccounts,
    Set<String> managerIds,
    List<TeamProduct> products,
    List<TeamCatalogRole> catalogRoles){ }
