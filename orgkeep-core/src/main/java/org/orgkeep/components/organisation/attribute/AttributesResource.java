package org.orgkeep.components.organisation.attribute;

import org.orgkeep.api.OrgAttributeService;
import org.orgkeep.api.model.OrgAttribute;
import org.orgkeep.api.model.Slug;
import org.orgkeep.web.CurrentRealm;
import org.orgkeep.web.security.OrgPermissions;
import io.quarkus.security.PermissionsAllowed;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;

/**
 * Exposed integrator attributes of an organisation, read by its own org admins (org-admin, so org-owner too) and
 * by the realm owner. Changing the attributes, and reading the non-exposed ones, is realm owner only: see
 * OrgAttributesResource.
 * <p>
 * Every method has an "org" path parameter: OrgPermissions checks that the caller administers that org.
 */
@Path("/organisations/{org}/attributes")
@PermissionsAllowed(OrgPermissions.ADMINISTER_ORG)
@Tag(name = "Organisation attributes", description = "Exposed attributes of an organisation, read by its org admins")
// added automatically for @RolesAllowed, declared explicitly here for @PermissionsAllowed
@SecurityRequirement(name = "SecurityScheme")
@RequiredArgsConstructor
public class AttributesResource {
    private final OrgAttributeService attributeService;
    private final CurrentRealm currentRealm;

    @GET
    @Operation(summary = "List the exposed attributes of the organisation",
            description = "Only the keys exposed in the tokens of the organisation's members and service "
                    + "accounts: whatever is in a member's token is already visible to that org. The others stay "
                    + "with the realm owner.")
    @APIResponse(responseCode = "200", description = "The exposed attributes, sorted by key")
    @APIResponse(responseCode = "401", description = "Not authenticated")
    @APIResponse(responseCode = "403", description = "Not an admin of this organisation, nor the realm owner")
    @APIResponse(responseCode = "404", description = "Unknown organisation")
    public List<OrgAttribute> list(@PathParam("org") @Slug String org) {
        return attributeService.listExposed(currentRealm.name(), org);
    }
}
