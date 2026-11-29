package org.orgkeep.api;

import org.orgkeep.api.model.ExposedAttributes;

import java.util.Set;

/**
 * The integrator attribute keys exposed, realm-wide, in the tokens of every organisation's members and service
 * accounts: see docs/design/organisations.md.
 */
public interface ExposedAttributeService {
    ExposedAttributes get(String realm);

    /**
     * Replaces the whole set of exposed keys: creates the mappers of the keys to add, removes those of the keys
     * to remove, only the differences.
     *
     * @throws org.orgkeep.api.exceptions.AttributeLimitReachedException if keys has more than
     *         org.orgkeep.api.model.OrgAttributes#MAX_EXPOSED entries
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress, after a short wait
     */
    ExposedAttributes update(String realm, Set<String> keys);
}
