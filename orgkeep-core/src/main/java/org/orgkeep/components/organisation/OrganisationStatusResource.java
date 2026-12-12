package org.orgkeep.components.organisation;

import org.orgkeep.api.OrgService;
import org.orgkeep.api.model.OrgStatus;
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
import org.eclipse.microprofile.openapi.annotations.responses.APIResponseSchema;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/**
 * The state of an organisation (enabled, enable or disable in progress), read by its own org admins (org-admin, so
 * org-owner too) and by the realm owner, who also has it on GET /api/admin/organisations/{org}.
 * <p>
 * Every method has an "org" path parameter: OrgPermissions checks that the caller administers that org.
 */
@Path("/organisations/{org}/status")
@PermissionsAllowed(OrgPermissions.ADMINISTER_ORG)
@Tag(name = "Organisation status", description = "State of an organisation, read by its org admins")
// added automatically for @RolesAllowed, declared explicitly here for @PermissionsAllowed
// ("SecurityScheme" is the default name of the scheme set by quarkus.smallrye-openapi.security-scheme)
@SecurityRequirement(name = "SecurityScheme")
@RequiredArgsConstructor
public class OrganisationStatusResource {
    private final OrgService orgService;
    private final CurrentRealm currentRealm;

    @GET
    @Operation(summary = "Get the status of the organisation",
            description = "Whether the organisation is enabled, and its operation: the disable or enable in progress "
                    + "or stopped on a failure, null when there is none. While it runs, changes to the organisation "
                    + "answer 409. Clients poll this endpoint while operation is not null and not failed.")
    @APIResponseSchema(value = OrgStatus.class, responseCode = "200", responseDescription = "The organisation's status")
    @APIResponse(responseCode = "401", description = "Not authenticated")
    @APIResponse(responseCode = "403", description = "Not an admin of this organisation, nor the realm owner")
    @APIResponse(responseCode = "404", description = "Unknown organisation")
    public OrgStatus get(@PathParam("org") @Slug String org) {
        return orgService.status(currentRealm.name(), org);
    }
}
