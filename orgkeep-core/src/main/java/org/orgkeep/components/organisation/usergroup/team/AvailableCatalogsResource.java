package org.orgkeep.components.organisation.usergroup.team;

import org.orgkeep.api.TeamService;
import org.orgkeep.api.model.Slug;
import org.orgkeep.api.model.CatalogRole;
import org.orgkeep.web.CurrentRealm;
import org.orgkeep.web.security.OrgPermissions;
import io.quarkus.security.PermissionsAllowed;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;

/**
 * The catalogs of an organisation and their catalog roles, as its org admins see them to configure their teams.
 */
@Path("/organisations/{org}/catalogs")
@PermissionsAllowed(OrgPermissions.ADMINISTER_ORG)
@Tag(name = "Teams", description = "What the teams of an organisation give, managed by its org admins")
@SecurityRequirement(name = "SecurityScheme")
@RequiredArgsConstructor
public class AvailableCatalogsResource {
    private final TeamService teamService;
    private final CurrentRealm currentRealm;

    @GET
    @Operation(summary = "List the catalogs of the organisation",
            description = "The names of the catalogs where the organisation has at least one product, sorted.")
    @APIResponse(responseCode = "200", description = "The catalog names",
            content = @Content(mediaType = "application/json", schema = @Schema(type = SchemaType.ARRAY, implementation = String.class)))
    @APIResponse(responseCode = "404", description = "Unknown organisation")
    public List<String> list(@PathParam("org") @Slug String org){
        return teamService.catalogs(currentRealm.name(), org);
    }

    @GET
    @Path("/{catalog}/roles")
    @Operation(summary = "List the catalog roles the org admins can give",
            description = "The roles of the catalog the realm owner made grantable by the org admins.")
    @APIResponse(responseCode = "200", description = "The grantable catalog roles",
            content = @Content(mediaType = "application/json", schema = @Schema(type = SchemaType.ARRAY, implementation = CatalogRole.class)))
    @APIResponse(responseCode = "404", description = "Unknown organisation or catalog, or no product of the organisation in it")
    public List<CatalogRole> roles(@PathParam("org") @Slug String org, @PathParam("catalog") @Slug String catalog){
        return teamService.grantableRoles(currentRealm.name(), org, catalog);
    }
}
