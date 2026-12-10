package org.orgkeep.components.organisation.usergroup.team;

import org.orgkeep.api.TeamService;
import org.orgkeep.api.model.Slug;
import org.orgkeep.api.model.AvailableProduct;
import org.orgkeep.web.CurrentRealm;
import org.orgkeep.web.security.OrgPermissions;
import io.quarkus.security.PermissionsAllowed;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;

/**
 * The products of an organisation, as its org admins see them to configure their teams.
 */
@Path("/organisations/{org}/products")
@PermissionsAllowed(OrgPermissions.ADMINISTER_ORG)
@Tag(name = "Teams", description = "What the teams of an organisation give, managed by its org admins")
@SecurityRequirement(name = "SecurityScheme")
@RequiredArgsConstructor
public class AvailableProductsResource {
    private final TeamService teamService;
    private final CurrentRealm currentRealm;

    @GET
    @Operation(summary = "List the products of the organisation",
            description = "The products assigned to it, with the quota of the organisation and the features it bought: "
                    + "what its teams can give. The quota of the organisation has a rule when it is full, 'limit': HARD "
                    + "(refuse the call past the quota) or SOFT (postpaid: the call goes through and the API records the "
                    + "overage). Only the realm owner sets it; the quotas of the teams are always hard.")
    @APIResponse(responseCode = "200", description = "The products",
            content = @Content(mediaType = "application/json", schema = @Schema(type = SchemaType.ARRAY, implementation = AvailableProduct.class)))
    @APIResponse(responseCode = "404", description = "Unknown organisation")
    public List<AvailableProduct> list(@PathParam("org") @Slug String org){
        return teamService.availableProducts(currentRealm.name(), org);
    }
}
