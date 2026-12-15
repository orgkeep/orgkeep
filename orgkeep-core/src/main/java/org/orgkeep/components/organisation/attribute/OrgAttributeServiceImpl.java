package org.orgkeep.components.organisation.attribute;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.OrganizationRepresentation;
import org.orgkeep.api.OrgAttributeService;
import org.orgkeep.api.exceptions.AttributeLimitReachedException;
import org.orgkeep.api.model.OrgAttribute;
import org.orgkeep.api.model.OrgAttributes;
import org.orgkeep.api.model.OrgGroups;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockMode;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.ResourceLocks;
import org.orgkeep.components.realm.attribute.ExposedAttributeMappers;
import org.orgkeep.repository.keycloak.KeycloakClientScopes;
import org.orgkeep.repository.keycloak.KeycloakGroups;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import org.orgkeep.util.LogSafe;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Integrator attributes of an organisation (see docs/design/organisations.md). The Keycloak Organization is the
 * source of truth (IntegratorAttributes); the mirror on /{org} only exists to reach the token through the native
 * User Attribute mapper.
 */
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class OrgAttributeServiceImpl implements OrgAttributeService {
    private static final String ORGANIZATION_SCOPE = "organization";

    private final KeycloakOrgs orgs;
    private final KeycloakGroups groups;
    private final KeycloakClientScopes scopes;
    private final ResourceLocks locks;

    /** A read, no lock: always from the Organization, never from the mirror. */
    @Override
    public List<OrgAttribute> list(String realm, String orgName) {
        OrganizationRepresentation org = orgs.getByName(realm, orgName);
        Set<String> exposed = exposedKeys(realm);
        return IntegratorAttributes.of(org).entrySet().stream()
                .map(entry -> new OrgAttribute(entry.getKey(), entry.getValue(), exposed.contains(entry.getKey())))
                .toList();
    }

    @Override
    public List<OrgAttribute> listExposed(String realm, String orgName) {
        OrganizationRepresentation org = orgs.getByName(realm, orgName);
        Set<String> exposed = exposedKeys(realm);
        return IntegratorAttributes.of(org).entrySet().stream()
                .filter(entry -> exposed.contains(entry.getKey()))
                .map(entry -> new OrgAttribute(entry.getKey(), entry.getValue(), true))
                .toList();
    }

    /**
     * ORG exclusive, short wait, like SeatServiceImpl.update: the Organization is written first, then the mirror
     * on /{org} is made to match it exactly. A retry of the same call is idempotent (the Organization write is a
     * no-op the second time) and repairs a mirror left behind by a failure between the two writes. Allowed
     * whatever the organisation's state, disabled included.
     */
    @Override
    public OrgAttribute set(String realm, String orgName, String key, String value) {
        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, orgName, LockMode.EXCLUSIVE))) {
            OrganizationRepresentation org = orgs.getByName(realm, orgName);
            Map<String, String> current = IntegratorAttributes.of(org);
            if (!current.containsKey(key) && current.size() >= OrgAttributes.MAX_PER_ORG) {
                throw AttributeLimitReachedException.perOrganisation(orgName, OrgAttributes.MAX_PER_ORG);
            }
            IntegratorAttributes.set(org, key, value);
            orgs.update(realm, org);
            mirror(realm, orgName, org);
            log.info("Attribute '{}' of organisation '{}' in realm '{}' set", LogSafe.of(key), LogSafe.of(orgName),
                    LogSafe.of(realm));
            return new OrgAttribute(key, value, exposedKeys(realm).contains(key));
        }
    }

    /** Same locking and order as {@link #set}: absent key still rewrites the mirror (repairs it), 204. */
    @Override
    public void remove(String realm, String orgName, String key) {
        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, orgName, LockMode.EXCLUSIVE))) {
            OrganizationRepresentation org = orgs.getByName(realm, orgName);
            IntegratorAttributes.remove(org, key);
            orgs.update(realm, org);
            mirror(realm, orgName, org);
            log.info("Attribute '{}' of organisation '{}' in realm '{}' removed", LogSafe.of(key), LogSafe.of(orgName),
                    LogSafe.of(realm));
        }
    }

    /** Keeps the mirror on /{org} exactly the integrator attributes just written on the Organization. */
    private void mirror(String realm, String orgName, OrganizationRepresentation org) {
        String path = OrgGroups.root(orgName);
        GroupRepresentation group = groups.find(realm, path)
                .orElseThrow(() -> new IllegalStateException("Organisation '%s' has no group %s".formatted(orgName, path)));
        groups.replaceAttributes(realm, group, IntegratorAttributes.mirror(group, IntegratorAttributes.of(org)));
    }

    private Set<String> exposedKeys(String realm) {
        return scopes.findId(realm, ORGANIZATION_SCOPE)
                .map(scopeId -> scopes.mappers(realm, scopeId).stream()
                        .flatMap(mapper -> ExposedAttributeMappers.keyOf(mapper).stream())
                        .collect(Collectors.toSet()))
                .orElseGet(Set::of);
    }
}
