package org.orgkeep.components.realm.login;

import org.orgkeep.api.LoginClientService;
import org.orgkeep.api.exceptions.InvalidRequestException;
import org.orgkeep.api.exceptions.LoginClientNotFoundException;
import org.orgkeep.api.exceptions.OrgkeepApiClientNotFoundException;
import org.orgkeep.api.model.LoginClient;
import org.orgkeep.api.model.OrgkeepApiClient;
import org.orgkeep.api.model.UpdateLoginClientRequest;
import org.orgkeep.api.model.UpdateOrgkeepApiClientRequest;
import org.orgkeep.components.catalog.CatalogSetup;
import org.orgkeep.config.KeycloakUrls;
import org.orgkeep.config.OrgkeepConfig;
import org.orgkeep.components.realm.ClientSecuritySettings;
import org.orgkeep.components.realm.lightweight.LightweightClients;
import org.orgkeep.repository.keycloak.KeycloakClients;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.ClientRepresentation;

import java.util.List;
import java.util.Map;
import java.util.Set;

@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class LoginClientServiceImpl implements LoginClientService {
    private final KeycloakClients clients;
    private final LightweightClients lightweightClients;
    private final CatalogSetup catalogSetup;
    private final LoginClientMapper loginClientMapper;
    private final KeycloakUrls keycloakUrls;
    private final OrgkeepConfig config;

    @Override
    public LoginClient get(String realm) {
        String clientUuid = loginClientUuid(realm);
        // the console is open to the realm owner in ON_PREM only (realm-owner includes the roles of RealmManagementRoles)
        String consoleUrl = config.mode() == OrgkeepConfig.Mode.ON_PREM ? keycloakUrls.console(realm) : null;
        return loginClientMapper.toLoginClient(clients.get(realm, clientUuid), keycloakUrls.issuer(realm), consoleUrl,
                defaultCatalogs(realm, clientUuid));
    }

    @Override
    public LoginClient update(String realm, UpdateLoginClientRequest request) {
        String clientUuid = loginClientUuid(realm);
        // checked before anything is changed
        Map<String, String> catalogScopeIds = catalogSetup.catalogScopeIds(realm);
        if (request.defaultCatalogs() != null) {
            List<String> unknown = request.defaultCatalogs().stream()
                    .filter(name -> !catalogScopeIds.containsKey(name))
                    .toList();
            if (!unknown.isEmpty()) {
                throw new InvalidRequestException("Not catalogs of realm '%s': %s".formatted(realm, unknown));
            }
        }

        // read, modify, write back: the admin API replaces the client with what it receives
        ClientRepresentation client = clients.get(realm, clientUuid);
        loginClientMapper.update(request, client);
        // the demo gets its tokens with the password grant: leave that setting as it is
        ClientSecuritySettings.apply(client, config.demo().enabled());
        clients.update(realm, clientUuid, client);
        if (request.defaultCatalogs() != null) {
            catalogSetup.setDefaultCatalogs(realm, clientUuid, catalogScopeIds, request.defaultCatalogs());
        }
        if (request.lightweightTokens() != null) {
            lightweightClients.apply(realm, clientUuid, request.lightweightTokens());
        }

        log.info("Login client of realm '{}' updated: redirect URIs {}, web origins {}, default catalogs {}, lightweight tokens {}, home URL {}",
                realm, request.redirectUris(), request.webOrigins(), request.defaultCatalogs(), request.lightweightTokens(), request.homeUrl());
        return get(realm);
    }

    @Override
    public OrgkeepApiClient getOrgkeepApiClient(String realm) {
        return loginClientMapper.toOrgkeepApiClient(clients.get(realm, orgkeepApiClientUuid(realm)), keycloakUrls.issuer(realm));
    }

    @Override
    public OrgkeepApiClient updateOrgkeepApiClient(String realm, UpdateOrgkeepApiClientRequest request) {
        String clientUuid = orgkeepApiClientUuid(realm);
        // read, modify, write back: the admin API replaces the client with what it receives
        ClientRepresentation client = clients.get(realm, clientUuid);
        loginClientMapper.update(request, client);
        ClientSecuritySettings.apply(client);
        clients.update(realm, clientUuid, client);
        log.info("Client '{}' of realm '{}' updated: redirect URIs {}, web origins {}",
                OrgkeepApiClient.CLIENT_ID, realm, request.redirectUris(), request.webOrigins());
        return getOrgkeepApiClient(realm);
    }

    /** Created with the realm (see RealmProvisioner.ensureDefaults). */
    private String orgkeepApiClientUuid(String realm) {
        return clients.findUuid(realm, OrgkeepApiClient.CLIENT_ID)
                .orElseThrow(() -> new OrgkeepApiClientNotFoundException(realm));
    }

    /** The default client scopes of the client that are catalogs. */
    private List<String> defaultCatalogs(String realm, String clientUuid) {
        Set<String> defaultScopeIds = clients.defaultScopeIds(realm, clientUuid);
        return catalogSetup.catalogScopeIds(realm).entrySet().stream()
                .filter(catalog -> defaultScopeIds.contains(catalog.getValue()))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }

    /** The login client is named after the realm (see RealmProvisioner.ensureDefaults). */
    private String loginClientUuid(String realm) {
        return clients.findUuid(realm, realm).orElseThrow(() -> new LoginClientNotFoundException(realm));
    }
}
