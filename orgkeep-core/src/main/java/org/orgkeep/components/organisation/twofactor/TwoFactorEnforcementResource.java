package org.orgkeep.components.organisation.twofactor;

import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponseSchema;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.orgkeep.api.TwoFactorService;
import org.orgkeep.api.model.Slug;
import org.orgkeep.api.model.TwoFactorEnforcedRequest;
import org.orgkeep.api.model.TwoFactorPolicy;
import org.orgkeep.web.CurrentRealm;

/**
 * The realm owner imposes the second factor on one organisation: its org admins can no longer lift it. Sub path of
 * /admin/organisations declared in its own class, like OrgSeatsResource.
 */
@Path("/admin/organisations/{org}/two-factor")
@RolesAllowed("realm-owner")
@Tag(name = "Two-factor authentication", description = "Second factor required by an organisation for its members")
@RequiredArgsConstructor
public class TwoFactorEnforcementResource {
    private final TwoFactorService twoFactorService;
    private final CurrentRealm currentRealm;
    private final JsonWebToken jwt;

    @PUT
    @Operation(summary = "Impose, or stop imposing, the second factor on the organisation",
            description = "Turning it on ends the sessions of every member. Turning it off leaves the org admin's own "
                    + "requirement as it is. Refused while the realm owner imposes it on all organisations.")
    @APIResponseSchema(value = TwoFactorPolicy.class, responseCode = "200", responseDescription = "The policy after the change")
    @APIResponse(responseCode = "400", description = "The body is missing or has no value")
    @APIResponse(responseCode = "404", description = "Unknown organisation, or without its root group")
    @APIResponse(responseCode = "409", description = "Imposed on all organisations, or a change is in progress")
    @APIResponse(responseCode = "500", description = "The realm has no two-factor setup (only when turning on)")
    public TwoFactorPolicy set(@PathParam("org") @Slug String org, @Valid @NotNull TwoFactorEnforcedRequest request) {
        return twoFactorService.setEnforced(currentRealm.name(), org, request.enforced(), jwt.getSubject());
    }
}
