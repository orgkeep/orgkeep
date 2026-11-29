package org.orgkeep.components.realm.attribute;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.orgkeep.api.ExposedAttributeService;
import org.orgkeep.api.exceptions.AttributeLimitReachedException;
import org.orgkeep.api.model.ExposedAttributes;
import org.orgkeep.api.model.OrgAttributes;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.ResourceLocks;
import org.orgkeep.repository.keycloak.KeycloakClientScopes;

import java.util.ArrayList;
import java.util.Set;
import java.util.TreeSet;

/**
 * The integrator attribute keys exposed, realm-wide, through the mappers of the "organization" client scope (see
 * docs/design/organisations.md): the mapper's existence is the source of truth, no list is kept elsewhere.
 */
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class ExposedAttributeServiceImpl implements ExposedAttributeService {
    private static final String ORGANIZATION_SCOPE = "organization";

    private final KeycloakClientScopes scopes;
    private final ResourceLocks locks;

    @Override
    public ExposedAttributes get(String realm) {
        return new ExposedAttributes(new ArrayList<>(currentKeys(realm, scopeId(realm))));
    }

    /**
     * EXPOSED_KEYS exclusive, short wait, alone: only the differences between the current and the requested set go
     * to Keycloak, so the same call again finishes a half-done change.
     */
    @Override
    public ExposedAttributes update(String realm, Set<String> keys) {
        try (HeldLocks ignored = locks.acquire(LockRequest.exposedKeys(realm))) {
            if (keys.size() > OrgAttributes.MAX_EXPOSED) {
                throw AttributeLimitReachedException.exposedKeys(OrgAttributes.MAX_EXPOSED);
            }
            String scopeId = scopeId(realm);
            Set<String> current = currentKeys(realm, scopeId);
            Set<String> toAdd = new TreeSet<>(keys);
            toAdd.removeAll(current);
            Set<String> toRemove = new TreeSet<>(current);
            toRemove.removeAll(keys);

            toAdd.forEach(key -> scopes.addMapper(realm, scopeId, ExposedAttributeMappers.toMapper(key)));
            if (!toRemove.isEmpty()) {
                scopes.mappers(realm, scopeId).stream()
                        .filter(mapper -> ExposedAttributeMappers.keyOf(mapper).filter(toRemove::contains).isPresent())
                        .forEach(mapper -> scopes.deleteMapper(realm, scopeId, mapper.getId()));
            }

            log.info("Exposed attributes of realm '{}' updated: added {}, removed {}", realm, toAdd, toRemove);
            return new ExposedAttributes(new ArrayList<>(currentKeys(realm, scopeId)));
        }
    }

    private Set<String> currentKeys(String realm, String scopeId) {
        Set<String> keys = new TreeSet<>();
        scopes.mappers(realm, scopeId).forEach(mapper -> ExposedAttributeMappers.keyOf(mapper).ifPresent(keys::add));
        return keys;
    }

    private String scopeId(String realm) {
        return scopes.findId(realm, ORGANIZATION_SCOPE).orElseThrow(() ->
                new IllegalStateException("Realm '%s' has no client scope '%s'".formatted(realm, ORGANIZATION_SCOPE)));
    }
}
