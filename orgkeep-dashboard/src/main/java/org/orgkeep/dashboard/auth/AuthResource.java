package org.orgkeep.dashboard.auth;

import io.quarkus.security.Authenticated;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.net.URI;

/**
 * Login entry point of the front: when nobody is logged in, the front navigates the browser here at once (a full
 * page load, not a fetch).
 * <p>
 * An anonymous call never reaches the method: @Authenticated fails, and the OIDC web-app mechanism answers with a
 * redirect to the Keycloak login page. Keycloak then sends the browser back to this same path with an authorization
 * code, Quarkus exchanges it for the tokens and creates the session cookie, and this time the method runs and
 * sends the browser back to the front. Close to Spring Security's oauth2Login(), minus the configuration class.
 * <p>
 * Logout has no endpoint: Quarkus intercepts /api/auth/logout itself (quarkus.oidc.logout.path).
 */
@Path("/auth")
public class AuthResource {

    // no @Inject: Quarkus injects a field annotated @ConfigProperty on its own (see ServerInfoResource)
    @ConfigProperty(name = "orgkeep.dashboard.url")
    String dashboardUrl;

    @GET
    @Path("/login")
    @Authenticated
    public Response login() {
        // The configured public URL, not uriInfo.getBaseUriBuilder(): behind a reverse proxy without forwarded
        // headers, the request's base URI would be the internal origin, not what the browser can reach (#37).
        // Trailing slash removed first, since a single one is then always added back.
        String url = dashboardUrl.endsWith("/") ? dashboardUrl.substring(0, dashboardUrl.length() - 1) : dashboardUrl;
        return Response.seeOther(URI.create(url + "/")).build();
    }
}
