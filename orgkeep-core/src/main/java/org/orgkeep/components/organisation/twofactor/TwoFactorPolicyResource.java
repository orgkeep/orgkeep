package org.orgkeep.components.organisation.twofactor;

import io.quarkus.security.PermissionsAllowed;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponseSchema;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.orgkeep.api.TwoFactorService;
import org.orgkeep.api.model.Slug;
import org.orgkeep.api.model.TwoFactorPolicy;
import org.orgkeep.api.model.TwoFactorRequiredRequest;
import org.orgkeep.web.CurrentRealm;
import org.orgkeep.web.security.OrgPermissions;

/**
 * The second factor policy of an organisation, read and set by its own org admins (org-admin, so org-owner too) and
 * by the realm owner. Every method has an "org" path parameter: OrgPermissions checks that the caller administers
 * that org. The realm owner's imposition is TwoFactorEnforcementResource.
 */
@Path("/organisations/{org}/two-factor")
@PermissionsAllowed(OrgPermissions.ADMINISTER_ORG)
@Tag(name = "Two-factor authentication", description = "Second factor required by an organisation for its members")
@SecurityRequirement(name = "SecurityScheme")
@RequiredArgsConstructor
public class TwoFactorPolicyResource {
    private final TwoFactorService twoFactorService;
    private final CurrentRealm currentRealm;
    private final JsonWebToken jwt;
    private final SecurityIdentity identity;

    @GET
    @Operation(summary = "Get the second factor policy of the organisation")
    @APIResponseSchema(value = TwoFactorPolicy.class, responseCode = "200", responseDescription = "The policy")
    @APIResponse(responseCode = "401", description = "Not authenticated")
    @APIResponse(responseCode = "403", description = "Not an admin of this organisation, nor the realm owner")
    @APIResponse(responseCode = "404", description = "Unknown organisation, or without its root group")
    public TwoFactorPolicy get(@PathParam("org") @Slug String org) {
        return twoFactorService.policy(currentRealm.name(), org);
    }

    @PUT
    @Operation(summary = "Require, or stop requiring, a second factor of the members",
            description = "Turning it on ends the sessions of every member of the organisation: those without a "
                    + "second factor set it up at their next login, members added later too. Repeating \"on\" ends "
                    + "the sessions again. It cannot be turned off while the realm owner imposes it.")
    @APIResponseSchema(value = TwoFactorPolicy.class, responseCode = "200", responseDescription = "The policy after the change")
    @APIResponse(responseCode = "400", description = "The body is missing or has no value")
    @APIResponse(responseCode = "401", description = "Not authenticated")
    @APIResponse(responseCode = "403", description = "Not an admin of this organisation, nor the realm owner")
    @APIResponse(responseCode = "404", description = "Unknown organisation, or without its root group")
    @APIResponse(responseCode = "409", description = "Imposed by the realm owner, or a change is in progress")
    @APIResponse(responseCode = "500", description = "The realm has no two-factor setup (only when turning on)")
    public TwoFactorPolicy set(@PathParam("org") @Slug String org, @Valid @NotNull TwoFactorRequiredRequest request) {
        return twoFactorService.setRequired(currentRealm.name(), org, request.required(), jwt.getSubject(),
                identity.hasRole("realm-owner"));
    }
}
