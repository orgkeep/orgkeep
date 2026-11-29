package org.orgkeep.components.realm.attribute;

import org.keycloak.representations.idm.ProtocolMapperRepresentation;
import org.orgkeep.api.model.OrgAttributes;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Shape of the protocol mapper that exposes one integrator attribute key of every organisation in a token, on the
 * "organization" client scope (see docs/design/organisations.md): claim "org.<key>". The mapper's existence is the
 * source of truth for exposure, read back by {@link #keyOf}: no list is kept elsewhere.
 */
public final class ExposedAttributeMappers {
    private static final String PROTOCOL_MAPPER = "oidc-usermodel-attribute-mapper";

    private ExposedAttributeMappers() {
    }

    public static ProtocolMapperRepresentation toMapper(String key) {
        Map<String, String> config = new HashMap<>();
        // the group mirror, not the plain key: see OrgAttributes.GROUP_MIRROR_PREFIX
        config.put("user.attribute", OrgAttributes.mirrorAttribute(key));
        config.put("claim.name", OrgAttributes.CLAIM_PREFIX + key);
        config.put("jsonType.label", "String");
        config.put("multivalued", "false");
        config.put("aggregate.attrs", "false");
        config.put("access.token.claim", "true");
        config.put("introspection.token.claim", "true");
        config.put("id.token.claim", "false");
        config.put("userinfo.token.claim", "false");
        config.put("lightweight.claim", "false");

        ProtocolMapperRepresentation mapper = new ProtocolMapperRepresentation();
        mapper.setName(OrgAttributes.CLAIM_PREFIX + key);
        mapper.setProtocol("openid-connect");
        mapper.setProtocolMapper(PROTOCOL_MAPPER);
        mapper.setConfig(config);
        return mapper;
    }

    /**
     * The key this mapper exposes, if it was created by {@link #toMapper}: its protocol mapper type, a claim name
     * "org." + a key passing {@link OrgAttributes#isIntegratorKey}, and a user.attribute equal to the group mirror
     * of that key ({@link OrgAttributes#mirrorAttribute}). Empty for the account_id mapper, the native
     * "organization" mapper, or any mapper added by hand in the console (another claim, or the plain key instead
     * of its mirror): none of them is ever read as an exposed key.
     */
    public static Optional<String> keyOf(ProtocolMapperRepresentation mapper) {
        if (!PROTOCOL_MAPPER.equals(mapper.getProtocolMapper()) || mapper.getConfig() == null) {
            return Optional.empty();
        }
        String claimName = mapper.getConfig().get("claim.name");
        String userAttribute = mapper.getConfig().get("user.attribute");
        if (claimName == null || userAttribute == null || !claimName.startsWith(OrgAttributes.CLAIM_PREFIX)) {
            return Optional.empty();
        }
        String key = claimName.substring(OrgAttributes.CLAIM_PREFIX.length());
        if (!OrgAttributes.mirrorAttribute(key).equals(userAttribute) || !OrgAttributes.isIntegratorKey(key)) {
            return Optional.empty();
        }
        return Optional.of(key);
    }
}
