package org.orgkeep.components.organisation.realign;

import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponseSchema;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.orgkeep.api.RealignService;
import org.orgkeep.api.model.RealignReport;
import org.orgkeep.api.model.Slug;
import org.orgkeep.web.CurrentRealm;

/**
 * Repairs an organisation after changes made outside of Orgkeep (the Keycloak console): realm owner only, an org admin
 * cannot make console changes.
 * <p>
 * Sub path of /admin/organisations declared in its own class, like OrgSeatsResource: a class at
 * /admin/organisations/{org} would also capture GET /admin/organisations/{org}.
 */
@Path("/admin/organisations/{org}/realign")
@RolesAllowed("realm-owner")
@Tag(name = "Organisation realign", description = "Bring the teams of an organisation back to what Orgkeep writes")
@RequiredArgsConstructor
public class OrgRealignResource {
    private final RealignService realignService;
    private final CurrentRealm currentRealm;

    @POST
    @Operation(summary = "Realign the teams of the organisation",
            description = "Brings the teams of the organisation, and the groups above them, back to what Orgkeep writes: "
                    + "roles and attributes added by hand (in the Keycloak console, for example) are removed, those "
                    + "removed by hand are written again. Memberships are not touched, nor are the groups under a team "
                    + "(reported as warnings). With dryRun=true nothing is written and no lock is taken: the report "
                    + "shows what would change. The report lists role and attribute names, never attribute values.")
    @APIResponseSchema(value = RealignReport.class, responseCode = "200",
            responseDescription = "What was changed, or what would be (applied is false for a dry run)")
    @APIResponse(responseCode = "400", description = "The organisation name is not a valid name")
    @APIResponse(responseCode = "404", description = "Unknown organisation, or an organisation without its root group")
    @APIResponse(responseCode = "409", description = "A change is in progress on the organisation, try again later (never for a dry run)")
    @APIResponse(responseCode = "500", description = "Keycloak failed in the middle of an apply: what was done stays, repeat the call to finish")
    public RealignReport realign(@PathParam("org") @Slug String org,
                                 @QueryParam("dryRun") @DefaultValue("false") boolean dryRun) {
        return realignService.realign(currentRealm.name(), org, dryRun);
    }
}
