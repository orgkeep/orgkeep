package org.orgkeep.components.realm.theme;

import org.orgkeep.api.LoginThemeService;
import org.orgkeep.api.model.LoginTheme;
import org.orgkeep.api.model.UpdateLoginThemeRequest;
import org.orgkeep.web.CurrentRealm;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponseSchema;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;

/**
 * Login theme of the login client, picked by the realm owner among the themes installed on this Keycloak server:
 * their own branding for the login pages every user of every organisation goes through.
 */
@Path("/admin/login-theme")
@RolesAllowed("realm-owner")
@Tag(name = "Login theme", description = "Login theme of the login client, managed by the realm owner")
@RequiredArgsConstructor
public class LoginThemeResource {
    private final LoginThemeService loginThemeService;
    private final CurrentRealm currentRealm;

    @GET
    @Path("/installed")
    @Operation(summary = "List the login themes installed on this Keycloak server")
    @APIResponse(responseCode = "200", description = "Names of the installed login themes, sorted")
    public List<String> installed() {
        return loginThemeService.listInstalled();
    }

    @GET
    @Operation(summary = "Get the login theme of the login client")
    @APIResponseSchema(value = LoginTheme.class, responseCode = "200",
            responseDescription = "theme null when none is set (the realm's own login theme applies, "
                    + "Keycloak's own by default)")
    @APIResponse(responseCode = "404", description = "The realm has no login client")
    public LoginTheme get() {
        return new LoginTheme(loginThemeService.getTheme(currentRealm.name()));
    }

    @PUT
    @Operation(summary = "Set the login theme of the login client",
            description = "Not checked against the installed themes: Keycloak itself tolerates an unknown theme "
                    + "and falls back to its default one.")
    @APIResponseSchema(value = LoginTheme.class, responseCode = "200", responseDescription = "Login theme set")
    @APIResponse(responseCode = "400", description = "Blank theme")
    @APIResponse(responseCode = "404", description = "The realm has no login client")
    public LoginTheme update(@Valid @NotNull UpdateLoginThemeRequest request) {
        return new LoginTheme(loginThemeService.setTheme(currentRealm.name(), request.theme()));
    }
}
