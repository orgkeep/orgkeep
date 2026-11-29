package org.orgkeep.repository.keycloak;

import org.orgkeep.api.exceptions.OrgNotFoundException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import lombok.RequiredArgsConstructor;
import org.keycloak.admin.client.CreatedResponseUtil;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.OrganizationResource;
import org.keycloak.representations.idm.MemberRepresentation;
import org.keycloak.representations.idm.OrganizationRepresentation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Keycloak organisations and their membership.
 */
@ApplicationScoped
@RequiredArgsConstructor
public class KeycloakOrgs {
    private static final int PAGE_SIZE = 100;

    private final Keycloak keycloak;

    /** @return the id of the new organisation, empty if one with this name already exists */
    public Optional<String> create(String realm, OrganizationRepresentation org) {
        try(Response response = keycloak.realm(realm).organizations().create(org)){
            if(KeycloakErrors.isConflict(response)){
                return Optional.empty();
            }
            return Optional.of(CreatedResponseUtil.getCreatedId(response));
        }
    }

    /**
     * @param q                   optional attribute query (Keycloak's q=, e.g. {@code customer_id:"C-42"}): when
     *                            given, search and briefRepresentation are ignored, Keycloak searches by attribute
     *                            through its own endpoint instead. That endpoint has no briefRepresentation
     *                            parameter and answers brief representations (measured against 26.0.12), so each
     *                            match is read again in full (GET organizations/{id}, one extra call per
     *                            organisation of the page): the attributes (e.g. assigned-products) are what the
     *                            caller needs, same as the briefRepresentation=false search path
     * @param briefRepresentation false reads the attributes of each organisation (e.g. assigned-products) in the
     *                            same call, instead of a second GET per organisation; ignored when q is given,
     *                            which always reads the full representation (see above)
     */
    public List<OrganizationRepresentation> search(String realm, String search, String q, int first, int max,
                                                    boolean briefRepresentation) {
        if (q != null) {
            return keycloak.realm(realm).organizations().searchByAttribute(q, first, max).stream()
                    .map(brief -> organisation(realm, brief.getId()).toRepresentation())
                    .toList();
        }
        return keycloak.realm(realm).organizations().search(search, false, first, max, briefRepresentation);
    }

    /**
     * The number of organisations matching the search or the attribute query, whatever the page: one call, no
     * organisation read. Keycloak has a dedicated count endpoint for each (q given: countByAttribute).
     */
    public long count(String realm, String search, String q) {
        if (q != null) {
            return keycloak.realm(realm).organizations().countByAttribute(q);
        }
        return keycloak.realm(realm).organizations().count(search);
    }

    /** Names of all the organisations of the realm, read page by page. */
    public List<String> names(String realm) {
        List<String> names = new ArrayList<>();
        int first = 0;
        List<OrganizationRepresentation> page;
        do {
            page = keycloak.realm(realm).organizations().search(null, false, first, PAGE_SIZE);
            page.forEach(org -> names.add(org.getName()));
            first += PAGE_SIZE;
        } while (page.size() == PAGE_SIZE);
        return names;
    }

    /** Full representation of the organisation with this exact name, in one call. */
    public Optional<OrganizationRepresentation> findByName(String realm, String name) {
        // search is a "contains" on name and domains: keep the exact name only. briefRepresentation=false asks for
        // the full representation directly, instead of a second GET organizations/{id}
        return keycloak.realm(realm).organizations().search(name, true, 0, 10, false).stream()
                .filter(org -> name.equals(org.getName()))
                .findFirst();
    }

    /** @throws OrgNotFoundException if no organisation has this name */
    public OrganizationRepresentation getByName(String realm, String name) {
        return findByName(realm, name).orElseThrow(() -> new OrgNotFoundException(realm, name));
    }

    /** Replaces the organisation with this full representation (read with {@link #getByName}). */
    public void update(String realm, OrganizationRepresentation org) {
        try(Response response = organisation(realm, org.getId()).update(org)){
            KeycloakErrors.requireSuccess(response, "Updating organisation " + org.getId());
        }
    }

    public void delete(String realm, String orgId) {
        try(Response response = organisation(realm, orgId).delete()){
            KeycloakErrors.requireSuccess(response, "Deleting organisation " + orgId);
        }
    }

    /**
     * Every member of the organisation, full representation (suspension attributes included: its only caller,
     * the disable loop, needs them). Keycloak pages them, 10 by default even without paging parameters (the
     * deprecated getAll() returned the first 10 only): read every page.
     * Keyed by id: a member added while the pages are read can shift one onto the next page.
     */
    public List<MemberRepresentation> members(String realm, String orgId) {
        Map<String, MemberRepresentation> members = new LinkedHashMap<>();
        List<MemberRepresentation> page;
        int first = 0;
        do {
            page = organisation(realm, orgId).members().list(first, PAGE_SIZE, false);
            page.forEach(member -> members.putIfAbsent(member.getId(), member));
            first += PAGE_SIZE;
        } while (page.size() == PAGE_SIZE);
        return new ArrayList<>(members.values());
    }

    /** Counted by Keycloak: the members are not loaded. */
    public long memberCount(String realm, String orgId) {
        return organisation(realm, orgId).members().count();
    }

    /**
     * Every member matching the search, full representation (requiredActions and emailVerified included), read
     * page by page until a short one: Keycloak searches the username, the email and the first name (spike Q1, Q2).
     * Keyed by id like {@link #members}: a member added while the pages are read can shift one onto the next page.
     */
    public List<MemberRepresentation> searchMembers(String realm, String orgId, String search) {
        Map<String, MemberRepresentation> members = new LinkedHashMap<>();
        List<MemberRepresentation> page;
        int first = 0;
        do {
            page = organisation(realm, orgId).members().search(search, false, first, PAGE_SIZE, false);
            page.forEach(member -> members.putIfAbsent(member.getId(), member));
            first += PAGE_SIZE;
        } while (page.size() == PAGE_SIZE);
        return new ArrayList<>(members.values());
    }

    public boolean isMember(String realm, String orgId, String userId) {
        try {
            organisation(realm, orgId).members().member(userId).toRepresentation();
            return true;
        } catch (WebApplicationException e) {
            if (!KeycloakErrors.isNotFound(e)) {
                throw e;
            }
            return false;
        }
    }

    /** Names of the organisations the user is a member of. */
    public List<String> organisationsOf(String realm, String userId) {
        return keycloak.realm(realm).organizations().members().getOrganizations(userId).stream()
                .map(OrganizationRepresentation::getName)
                .toList();
    }

    /** @return false if the user is already a member */
    public boolean addMember(String realm, String orgId, String userId) {
        try(Response response = organisation(realm, orgId).members().addMember(userId)){
            if(KeycloakErrors.isConflict(response)){
                return false;
            }
            KeycloakErrors.requireSuccess(response, "Adding user %s to organisation %s".formatted(userId, orgId));
            return true;
        }
    }

    public void removeMember(String realm, String orgId, String userId) {
        try(Response response = organisation(realm, orgId).members().member(userId).delete()){
            KeycloakErrors.requireSuccess(response, "Removing user %s from organisation %s".formatted(userId, orgId));
        }
    }

    private OrganizationResource organisation(String realm, String orgId) {
        return keycloak.realm(realm).organizations().get(orgId);
    }
}
