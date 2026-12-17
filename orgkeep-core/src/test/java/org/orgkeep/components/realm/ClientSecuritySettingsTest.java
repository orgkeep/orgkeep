package org.orgkeep.components.realm;

import org.junit.jupiter.api.Test;
import org.keycloak.representations.idm.ClientRepresentation;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientSecuritySettingsTest {

    private static ClientRepresentation brokenClient() {
        ClientRepresentation client = new ClientRepresentation();
        client.setPublicClient(false);
        client.setBearerOnly(true);
        client.setStandardFlowEnabled(false);
        client.setImplicitFlowEnabled(true);
        client.setDirectAccessGrantsEnabled(true);
        client.setServiceAccountsEnabled(true);
        client.setAttributes(new HashMap<>(Map.of("custom.attribute", "kept")));
        return client;
    }

    @Test
    void applySetsEverythingBack() {
        ClientRepresentation client = brokenClient();

        assertTrue(ClientSecuritySettings.apply(client));

        assertTrue(client.isPublicClient());
        assertFalse(client.isBearerOnly());
        assertTrue(client.isStandardFlowEnabled());
        assertFalse(client.isImplicitFlowEnabled());
        assertFalse(client.isDirectAccessGrantsEnabled());
        assertFalse(client.isServiceAccountsEnabled());
        assertEquals("S256", client.getAttributes().get("pkce.code.challenge.method"));
        assertEquals("kept", client.getAttributes().get("custom.attribute"));
        assertFalse(ClientSecuritySettings.apply(client), "a second call changes nothing");
    }

    @Test
    void applyWithPasswordGrantAllowedLeavesDirectAccessGrantsAlone() {
        ClientRepresentation client = brokenClient();

        assertTrue(ClientSecuritySettings.apply(client, true));

        assertTrue(client.isDirectAccessGrantsEnabled());
        assertTrue(client.isPublicClient());
        assertFalse(client.isImplicitFlowEnabled());
        assertEquals("S256", client.getAttributes().get("pkce.code.challenge.method"));
    }

    @Test
    void applyWithPasswordGrantAllowedReportsNoChangeOnAnOtherwiseCorrectClient() {
        ClientRepresentation client = brokenClient();
        ClientSecuritySettings.apply(client, true);

        assertFalse(ClientSecuritySettings.apply(client, true));
        client.setDirectAccessGrantsEnabled(false);
        assertFalse(ClientSecuritySettings.apply(client, true));
        assertFalse(client.isDirectAccessGrantsEnabled());
    }
}
