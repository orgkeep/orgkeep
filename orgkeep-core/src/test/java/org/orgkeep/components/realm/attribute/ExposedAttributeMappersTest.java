package org.orgkeep.components.realm.attribute;

import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.ProtocolMapperRepresentation;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pure unit tests: no Keycloak call. */
class ExposedAttributeMappersTest {

    @Test
    void toMapperHasTheExpectedShape() {
        ProtocolMapperRepresentation mapper = ExposedAttributeMappers.toMapper("customer_id");

        assertEquals("org.customer_id", mapper.getName());
        assertEquals("openid-connect", mapper.getProtocol());
        assertEquals("oidc-usermodel-attribute-mapper", mapper.getProtocolMapper());
        Map<String, String> config = mapper.getConfig();
        // the group mirror, not the plain key (see OrgAttributes.GROUP_MIRROR_PREFIX): a plain "website" or
        // "locale" would also be read by Keycloak's native "profile" scope mappers
        assertEquals("attr.customer_id", config.get("user.attribute"));
        assertEquals("org.customer_id", config.get("claim.name"));
        assertEquals("String", config.get("jsonType.label"));
        assertEquals("false", config.get("multivalued"));
        assertEquals("false", config.get("aggregate.attrs"));
        assertEquals("true", config.get("access.token.claim"));
        assertEquals("true", config.get("introspection.token.claim"));
        assertEquals("false", config.get("id.token.claim"));
        assertEquals("false", config.get("userinfo.token.claim"));
        assertEquals("false", config.get("lightweight.claim"));
    }

    @Test
    void keyOfReadsBackTheKeyOfAToMapperMapper() {
        assertEquals(Optional.of("customer_id"), ExposedAttributeMappers.keyOf(ExposedAttributeMappers.toMapper("customer_id")));
    }

    @Test
    void keyOfIsEmptyForTheAccountIdMapper() {
        ProtocolMapperRepresentation accountId = attributeMapper("account_id", "account-id");

        assertTrue(ExposedAttributeMappers.keyOf(accountId).isEmpty());
    }

    @Test
    void keyOfIsEmptyForTheNativeOrganizationMapper() {
        ProtocolMapperRepresentation nativeMapper = new ProtocolMapperRepresentation();
        nativeMapper.setName("organization");
        nativeMapper.setProtocolMapper("oidc-organization-membership-mapper");
        nativeMapper.setConfig(Map.of("claim.name", "organization"));

        assertTrue(ExposedAttributeMappers.keyOf(nativeMapper).isEmpty());
    }

    // added by hand in the console: same protocol mapper type, another claim unrelated to "org."
    @Test
    void keyOfIsEmptyForAConsoleAddedMapperOfAnotherClaim() {
        assertTrue(ExposedAttributeMappers.keyOf(attributeMapper("full_name", "full_name")).isEmpty());
    }

    // the claim starts with "org." but the key does not pass isIntegratorKey (kebab-case, like Orgkeep's own)
    @Test
    void keyOfIsEmptyForAnInvalidKey() {
        assertTrue(ExposedAttributeMappers.keyOf(attributeMapper("org.max-members", "max-members")).isEmpty());
    }

    // user.attribute does not match the key in the claim name: not a mapper toMapper would have created
    @Test
    void keyOfIsEmptyWhenUserAttributeDiffersFromTheClaimKey() {
        assertTrue(ExposedAttributeMappers.keyOf(attributeMapper("org.customer_id", "another_attribute")).isEmpty());
    }

    // the plain key, not its mirror: a mapper pointed at the Organization/user attribute directly, not the group
    // mirror, is not one toMapper would have created either
    @Test
    void keyOfIsEmptyWhenUserAttributeIsThePlainKeyNotTheMirror() {
        assertTrue(ExposedAttributeMappers.keyOf(attributeMapper("org.customer_id", "customer_id")).isEmpty());
    }

    private static ProtocolMapperRepresentation attributeMapper(String claimName, String userAttribute) {
        ProtocolMapperRepresentation mapper = new ProtocolMapperRepresentation();
        mapper.setProtocolMapper("oidc-usermodel-attribute-mapper");
        Map<String, String> config = new HashMap<>();
        config.put("claim.name", claimName);
        config.put("user.attribute", userAttribute);
        mapper.setConfig(config);
        return mapper;
    }
}
