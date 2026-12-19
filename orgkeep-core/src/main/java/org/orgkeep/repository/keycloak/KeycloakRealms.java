package org.orgkeep.repository.keycloak;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import lombok.RequiredArgsConstructor;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.RealmResource;
import org.keycloak.admin.client.resource.UserProfileResource;
import org.keycloak.representations.idm.RealmRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.keycloak.representations.info.ThemeInfoRepresentation;
import org.keycloak.representations.userprofile.config.UPAttribute;
import org.keycloak.representations.userprofile.config.UPConfig;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@ApplicationScoped
@RequiredArgsConstructor
public class KeycloakRealms {
    private final Keycloak keycloak;

    /** @return false if a realm with this name already exists */
    public boolean create(RealmRepresentation realm) {
        try {
            keycloak.realms().create(realm);
            return true;
        } catch (WebApplicationException e) {
            if (e.getResponse().getStatus() == Response.Status.CONFLICT.getStatusCode()) {
                return false;
            }
            throw e;
        }
    }

    public boolean exists(String realm) {
        try {
            keycloak.realm(realm).toRepresentation();
            return true;
        } catch (WebApplicationException e) {
            // only a 404 means "absent": a 401/403/500 must not be mistaken for a missing realm
            if (!KeycloakErrors.isNotFound(e)) {
                throw e;
            }
            return false;
        }
    }

    public String id(String realm) {
        return keycloak.realm(realm).toRepresentation().getId();
    }

    /** The realm as Keycloak returns it. */
    public RealmRepresentation representation(String realm) {
        return keycloak.realm(realm).toRepresentation();
    }

    /**
     * Names of the login themes installed on this Keycloak server (not specific to any realm), sorted: for the
     * picklist the realm owner chooses the login client's theme from.
     */
    public List<String> installedLoginThemes() {
        List<ThemeInfoRepresentation> login = keycloak.serverInfo().getInfo().getThemes().get("login");
        return login == null ? List.of() : login.stream()
                .map(ThemeInfoRepresentation::getName)
                .sorted()
                .toList();
    }

    /**
     * Partial realm update: only the non-null fields of partial are changed, the rest of the realm is untouched
     * (measured, see realm-bootstrap.md); an empty string ("") clears a string field (e.g. passwordPolicy).
     */
    public void update(String realm, RealmRepresentation partial) {
        keycloak.realm(realm).update(partial);
    }

    /** The composite realm role every user of the realm gets ("default-roles-{realm}"). */
    public String defaultRoleName(String realm) {
        return keycloak.realm(realm).toRepresentation().getDefaultRole().getName();
    }

    /** Names of the composites of the realm role that are roles of the client clientId. */
    public Set<String> clientRoleComposites(String realm, String realmRole, String clientId) {
        RealmResource realmResource = keycloak.realm(realm);
        return realmResource.roles().get(realmRole).getClientRoleComposites(clientUuid(realmResource, realm, clientId))
                .stream()
                .map(RoleRepresentation::getName)
                .collect(Collectors.toSet());
    }

    /**
     * Adds these roles of the client clientId to the composites of the realm role realmRole, in one call.
     * Idempotent: Keycloak ignores a composite already there.
     */
    public void addClientRolesToComposite(String realm, String realmRole, String clientId, Collection<String> roleNames) {
        if (roleNames.isEmpty()) {
            return;
        }
        RealmResource realmResource = keycloak.realm(realm);
        String clientUuid = clientUuid(realmResource, realm, clientId);
        List<RoleRepresentation> roles = roleNames.stream()
                .map(name -> realmResource.clients().get(clientUuid).roles().get(name).toRepresentation())
                .toList();
        realmResource.roles().get(realmRole).addComposites(roles);
    }

    /** Removes these roles of the client clientId from the composites of the realm role realmRole, in one call. */
    public void removeClientRolesFromComposite(String realm, String realmRole, String clientId,
                                               Collection<String> roleNames) {
        if (roleNames.isEmpty()) {
            return;
        }
        RealmResource realmResource = keycloak.realm(realm);
        String clientUuid = clientUuid(realmResource, realm, clientId);
        List<RoleRepresentation> roles = realmResource.roles().get(realmRole).getClientRoleComposites(clientUuid)
                .stream()
                .filter(role -> roleNames.contains(role.getName()))
                .toList();
        if (!roles.isEmpty()) {
            realmResource.roles().get(realmRole).deleteComposites(roles);
        }
    }

    private static String clientUuid(RealmResource realmResource, String realm, String clientId) {
        return realmResource.clients().findByClientId(clientId).stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No client '%s' in realm '%s'".formatted(clientId, realm)))
                .getId();
    }

    /**
     * The realm's "smtpServer" map, as Keycloak returns it (password masked), a mutable copy; an empty map when
     * Keycloak returns null.
     */
    public Map<String, String> smtpServer(String realm) {
        Map<String, String> smtpServer = keycloak.realm(realm).toRepresentation().getSmtpServer();
        return smtpServer == null ? new HashMap<>() : new HashMap<>(smtpServer);
    }

    /**
     * Replaces the realm's "smtpServer" map with the one given (partial realm update, the rest of the realm is
     * untouched): Keycloak replaces the whole map with the one it receives, an empty map clears it, null is ignored.
     */
    public void setSmtpServer(String realm, Map<String, String> smtpServer) {
        RealmRepresentation update = new RealmRepresentation();
        update.setSmtpServer(smtpServer);
        keycloak.realm(realm).update(update);
    }

    /** The value of a realm attribute, empty when the realm does not have it. */
    public Optional<String> attribute(String realm, String name) {
        Map<String, String> attributes = keycloak.realm(realm).toRepresentation().getAttributes();
        return attributes == null ? Optional.empty() : Optional.ofNullable(attributes.get(name));
    }

    /** Sets one realm attribute: the other ones are kept. */
    public void setAttribute(String realm, String name, String value) {
        // Keycloak replaces the whole map of attributes with the one it receives (the ones left out are removed): all
        // the current attributes are sent back with this one. The other fields of the realm are left out of the update
        Map<String, String> attributes = new HashMap<>();
        Map<String, String> current = keycloak.realm(realm).toRepresentation().getAttributes();
        if (current != null) {
            attributes.putAll(current);
        }
        attributes.put(name, value);
        RealmRepresentation update = new RealmRepresentation();
        update.setAttributes(attributes);
        keycloak.realm(realm).update(update);
    }

    /** Removes one realm attribute (nothing happens when absent): the other ones are kept. */
    public void removeAttribute(String realm, String name) {
        Map<String, String> current = keycloak.realm(realm).toRepresentation().getAttributes();
        if (current == null || !current.containsKey(name)) {
            return;
        }
        Map<String, String> attributes = new HashMap<>(current);
        attributes.remove(name);
        RealmRepresentation update = new RealmRepresentation();
        update.setAttributes(attributes);
        keycloak.realm(realm).update(update);
    }

    /** Whether the realm role exists. */
    public boolean realmRoleExists(String realm, String roleName) {
        try {
            keycloak.realm(realm).roles().get(roleName).toRepresentation();
            return true;
        } catch (WebApplicationException e) {
            if (!KeycloakErrors.isNotFound(e)) {
                throw e;
            }
            return false;
        }
    }

    /** Creates the realm role unless it exists (a 409 from a concurrent creation counts as existing). */
    public void createRealmRoleIfAbsent(String realm, String roleName, String description) {
        if (realmRoleExists(realm, roleName)) {
            return;
        }
        RoleRepresentation role = new RoleRepresentation();
        role.setName(roleName);
        role.setDescription(description);
        try {
            keycloak.realm(realm).roles().create(role);
        } catch (WebApplicationException e) {
            if (e.getResponse().getStatus() != Response.Status.CONFLICT.getStatusCode()) {
                throw e;
            }
        }
    }

    /** Makes the realm role child a composite of the realm role parent. Idempotent: Keycloak ignores one already there. */
    public void addRealmRoleToComposite(String realm, String parent, String child) {
        RealmResource realmResource = keycloak.realm(realm);
        RoleRepresentation childRole = realmResource.roles().get(child).toRepresentation();
        realmResource.roles().get(parent).addComposites(List.of(childRole));
    }

    /** The names of the roles that are direct composites of the realm role. */
    public List<String> realmRoleComposites(String realm, String roleName) {
        return keycloak.realm(realm).roles().get(roleName).getRoleComposites().stream()
                .map(RoleRepresentation::getName)
                .toList();
    }

    /** Alias of the flow the realm binds to its browser logins. */
    public String browserFlow(String realm) {
        return keycloak.realm(realm).toRepresentation().getBrowserFlow();
    }

    /** Binds the flow with this alias to the realm's browser logins (partial update, the rest is untouched). */
    public void setBrowserFlow(String realm, String flowAlias) {
        RealmRepresentation update = new RealmRepresentation();
        update.setBrowserFlow(flowAlias);
        keycloak.realm(realm).update(update);
    }

    /** Without an SMTP host, Keycloak cannot send any email of the realm. */
    public boolean hasSmtpServer(String realm) {
        String host = smtpServer(realm).get("host");
        return host != null && !host.isBlank();
    }

    public void delete(String realm) {
        keycloak.realm(realm).remove();
    }

    /**
     * Declares these attributes in the realm's user profile, read then written back whole: the admin API replaces
     * the whole configuration. Idempotent, an attribute already declared with that name is left as is (its
     * permissions and validators are not touched). Called only at realm creation (see RealmProvisionerImpl): a
     * realm created before this declaration existed is never caught up (no migration in 0.x).
     */
    public void declareUserAttributes(String realm, List<UPAttribute> attributes) {
        UserProfileResource userProfile = keycloak.realm(realm).users().userProfile();
        UPConfig config = userProfile.getConfiguration();
        boolean changed = false;
        for (UPAttribute attribute : attributes) {
            if (config.getAttribute(attribute.getName()) == null) {
                config.addOrReplaceAttribute(attribute);
                changed = true;
            }
        }
        if (changed) {
            userProfile.update(config);
        }
    }
}
