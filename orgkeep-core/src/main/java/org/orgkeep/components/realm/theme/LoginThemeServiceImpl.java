package org.orgkeep.components.realm.theme;

import org.orgkeep.api.LoginThemeService;
import org.orgkeep.api.exceptions.LoginClientNotFoundException;
import org.orgkeep.repository.keycloak.KeycloakClients;
import org.orgkeep.repository.keycloak.KeycloakRealms;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class LoginThemeServiceImpl implements LoginThemeService {
    private final KeycloakRealms realms;
    private final KeycloakClients clients;

    @Override
    public List<String> listInstalled() {
        return realms.installedLoginThemes();
    }

    @Override
    public String getTheme(String realm) {
        return clients.loginTheme(realm, loginClientUuid(realm)).orElse(null);
    }

    @Override
    public String setTheme(String realm, String theme) {
        clients.setLoginTheme(realm, loginClientUuid(realm), theme);
        log.info("Login theme '{}' set on the login client of realm '{}'", theme, realm);
        return theme;
    }

    /** The login client is named after the realm (see RealmProvisioner.ensureDefaults). */
    private String loginClientUuid(String realm) {
        return clients.findUuid(realm, realm).orElseThrow(() -> new LoginClientNotFoundException(realm));
    }
}
