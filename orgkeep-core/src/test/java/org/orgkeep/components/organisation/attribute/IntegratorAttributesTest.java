package org.orgkeep.components.organisation.attribute;

import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.OrganizationRepresentation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure unit tests: no Keycloak call, only representations in memory. Covers key recognition (Orgkeep's own
 * kebab-case attributes are ignored) and that the mirror leaves non-integrator group attributes alone.
 */
class IntegratorAttributesTest {

    @Test
    void ofReadsOnlyIntegratorKeysSortedByKey() {
        OrganizationRepresentation org = orgWith(Map.of(
                "customer_id", "C-42",
                "contract_ref", "REF-1",
                "max-members", "20",
                "assigned-products", "prod/billing"));

        assertEquals(Map.of("customer_id", "C-42", "contract_ref", "REF-1"), IntegratorAttributes.of(org));
    }

    @Test
    void ofIgnoresOrgkeepsOwnKebabCaseAttributes() {
        OrganizationRepresentation org = orgWith(Map.of("max-members", "20", "disabled-members", "u1"));

        assertTrue(IntegratorAttributes.of(org).isEmpty());
    }

    @Test
    void setThenOfReadsBack() {
        OrganizationRepresentation org = new OrganizationRepresentation();
        IntegratorAttributes.set(org, "customer_id", "C-42");

        assertEquals("C-42", IntegratorAttributes.of(org).get("customer_id"));
    }

    @Test
    void removeIsIdempotentOnAnAbsentKey() {
        OrganizationRepresentation org = new OrganizationRepresentation();
        IntegratorAttributes.remove(org, "customer_id");

        assertTrue(IntegratorAttributes.of(org).isEmpty());
    }

    @Test
    void mirrorLeavesNonIntegratorGroupAttributesAlone() {
        GroupRepresentation group = new GroupRepresentation();
        Map<String, List<String>> existing = new HashMap<>();
        existing.put("max-members", List.of("20"));
        existing.put("attr.customer_id", List.of("stale"));
        group.setAttributes(existing);

        Map<String, List<String>> mirrored = IntegratorAttributes.mirror(group, Map.of("customer_id", "C-42"));

        assertEquals(List.of("20"), mirrored.get("max-members"));
        assertEquals(List.of("C-42"), mirrored.get("attr.customer_id"));
        assertEquals(2, mirrored.size());
    }

    @Test
    void mirrorDropsAKeyNoLongerOnTheOrganization() {
        GroupRepresentation group = new GroupRepresentation();
        group.setAttributes(Map.of("attr.customer_id", List.of("C-42"), "attr.contract_ref", List.of("REF-1")));

        Map<String, List<String>> mirrored = IntegratorAttributes.mirror(group, Map.of("customer_id", "C-42"));

        assertEquals(Map.of("attr.customer_id", List.of("C-42")), mirrored);
    }

    // the mirror is written under a prefixed name (OrgAttributes.GROUP_MIRROR_PREFIX): a group attribute that
    // happens to share a plain key's name (e.g. set by hand in the console) is not mistaken for the mirror and is
    // left alone, even though it is dropped from the attributes map passed in
    @Test
    void mirrorNeverTouchesAPlainGroupAttributeEvenIfItLooksLikeAnIntegratorKey() {
        GroupRepresentation group = new GroupRepresentation();
        group.setAttributes(Map.of("customer_id", List.of("set by hand in the console")));

        Map<String, List<String>> mirrored = IntegratorAttributes.mirror(group, Map.of());

        assertEquals(List.of("set by hand in the console"), mirrored.get("customer_id"));
    }

    private static OrganizationRepresentation orgWith(Map<String, String> attributes) {
        OrganizationRepresentation org = new OrganizationRepresentation();
        Map<String, List<String>> values = new HashMap<>();
        attributes.forEach((name, value) -> values.put(name, List.of(value)));
        org.setAttributes(values);
        return org;
    }
}
