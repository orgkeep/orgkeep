package org.orgkeep.components.organisation.attribute;

import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.OrganizationRepresentation;
import org.orgkeep.api.model.OrgAttributes;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Integrator attributes of an organisation (see docs/design/organisations.md): free key/value pairs on the
 * Keycloak Organization, the source of truth, one value each. Told apart from Orgkeep's own attributes
 * (max-members, assigned-products, disabled-members...) by {@link OrgAttributes#isIntegratorKey}: these methods
 * never touch an attribute that is not an integrator key.
 * <p>
 * These methods only change a representation: the caller saves it (KeycloakOrgs.update for the Organization,
 * KeycloakGroups.replaceAttributes for the mirror on /{org}), under the ORG exclusive lock of the organisation.
 */
public final class IntegratorAttributes {
    private IntegratorAttributes() {
    }

    /** Sorted by key: every integrator attribute of the Organization, first value of each. */
    public static Map<String, String> of(OrganizationRepresentation org) {
        Map<String, String> result = new TreeMap<>();
        Map<String, List<String>> attributes = org.getAttributes();
        if (attributes == null) {
            return result;
        }
        attributes.forEach((key, values) -> {
            if (OrgAttributes.isIntegratorKey(key) && values != null && !values.isEmpty()) {
                result.put(key, values.getFirst());
            }
        });
        return result;
    }

    public static void set(OrganizationRepresentation org, String key, String value) {
        if (org.getAttributes() == null) {
            org.setAttributes(new HashMap<>());
        }
        org.getAttributes().put(key, List.of(value));
    }

    /** Idempotent: an absent key does nothing. */
    public static void remove(OrganizationRepresentation org, String key) {
        if (org.getAttributes() != null) {
            org.getAttributes().remove(key);
        }
    }

    /**
     * Makes the group's integrator attributes exactly this map, leaving every other attribute of the group
     * (e.g. Orgkeep's own) untouched. Written under a prefixed name ({@link OrgAttributes#mirrorAttribute}): a
     * plain key (e.g. "website") would also match a native "profile" scope mapper and leak into every token
     * through a scope Orgkeep does not control, even when the key is never exposed by Orgkeep itself.
     *
     * @return the group's attributes to write back (KeycloakGroups.replaceAttributes)
     */
    public static Map<String, List<String>> mirror(GroupRepresentation group, Map<String, String> attributes) {
        Map<String, List<String>> result = new HashMap<>();
        if (group.getAttributes() != null) {
            group.getAttributes().forEach((key, values) -> {
                if (!OrgAttributes.isMirrorAttribute(key)) {
                    result.put(key, values);
                }
            });
        }
        attributes.forEach((key, value) -> result.put(OrgAttributes.mirrorAttribute(key), List.of(value)));
        return result;
    }
}
