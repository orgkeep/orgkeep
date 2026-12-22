package org.orgkeep.components.organisation.usergroup;

import org.orgkeep.api.model.Slug;
import org.orgkeep.api.model.TeamManagerRoles;
import org.orgkeep.web.security.OrgRoles;
import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;

/**
 * The teams the caller manages in an org, for the screen "my teams". Any authenticated caller may ask: the answer
 * comes from the roles of their own token and nothing else, so an org they have no role in gives an empty list and
 * reveals nothing about it.
 */
@Path("/organisations/{org}/managed-teams")
@Authenticated
@Tag(name = "Organisation user groups", description = "User groups of an organisation, managed by its org admins")
@SecurityRequirement(name = "SecurityScheme")
@RequiredArgsConstructor
public class ManagedTeamsResource {
    // a request-scoped proxy (a normal scope): each call reads the identity of the request in progress
    private final SecurityIdentity identity;

    @GET
    @Operation(summary = "The teams the caller manages", description = "Sorted by name. Read from the caller's token: "
            + "an org admin who manages no team gets an empty list (they have the list of the teams).")
    @APIResponse(responseCode = "200", description = "The names of the teams",
            content = @Content(mediaType = "application/json", schema = @Schema(type = SchemaType.ARRAY, implementation = String.class)))
    public List<String> managedTeams(@PathParam("org") @Slug String org) {
        // "org-acme:team-manager:" : a clientId never contains ":", so the prefix cannot match another org
        String prefix = OrgRoles.qualified(org, TeamManagerRoles.PREFIX);
        return identity.getRoles().stream()
                .filter(role -> role.startsWith(prefix))
                .map(role -> role.substring(prefix.length()))
                .filter(team -> !team.isEmpty())
                .sorted()
                .toList();
    }
}
