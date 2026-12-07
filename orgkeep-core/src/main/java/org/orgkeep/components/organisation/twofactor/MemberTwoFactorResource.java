package org.orgkeep.components.organisation.twofactor;

import io.quarkus.security.PermissionsAllowed;
import io.quarkus.security.UnauthorizedException;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.orgkeep.api.TwoFactorService;
import org.orgkeep.api.model.Slug;
import org.orgkeep.web.CurrentRealm;
import org.orgkeep.web.security.OrgPermissions;

/**
 * Reset of a member's second factor by an org admin (or the realm owner). The caller is the subject of the call's
 * token, read here and passed down; the resource also says whether the caller is the realm owner.
 */
@Path("/organisations/{org}/members/{userId}/two-factor")
@PermissionsAllowed(OrgPermissions.ADMINISTER_ORG)
@Tag(name = "Two-factor authentication", description = "Second factor required by an organisation for its members")
@SecurityRequirement(name = "SecurityScheme")
@RequiredArgsConstructor
public class MemberTwoFactorResource {
    private final TwoFactorService twoFactorService;
    private final CurrentRealm currentRealm;
    // a client proxy of a request scoped bean: each call reads the token of the current request
    private final JsonWebToken jwt;
    // a normal-scoped bean, resolved per request: safe to inject here, never copied into a field
    private final SecurityIdentity identity;

    @DELETE
    @Operation(summary = "Reset the second factor of a member",
            description = "Removes the authenticator app(s) of the member (lost phone) and ends their sessions. "
                    + "Calling it again changes nothing but ends the sessions again. If the organisation requires a "
                    + "second factor, the member sets one up again at their next login. Works on a disabled or "
                    + "suspended member. Refused (409): on oneself, on an owner of the organisation unless the caller "
                    + "is the realm owner, while another change is in progress on the member.")
    @APIResponse(responseCode = "204", description = "Done")
    @APIResponse(responseCode = "401", description = "Not authenticated, or the token has no subject")
    @APIResponse(responseCode = "403", description = "Not an admin of this organisation, nor the realm owner")
    @APIResponse(responseCode = "404", description = "Unknown organisation, or the user is not a member of it")
    @APIResponse(responseCode = "409", description = "The member is the caller, or an owner and the caller is not the "
            + "realm owner; or a change is in progress (try again later)")
    public void reset(@PathParam("org") @Slug String org, @PathParam("userId") String userId) {
        // every token the core accepts has a sub (a lightweight one is refused by LightweightTokenFilter): without
        // it the caller cannot be told from the member (the check on oneself), so the call is refused
        String callerId = jwt.getSubject();
        if (callerId == null || callerId.isBlank()) {
            throw new UnauthorizedException("The token has no subject");
        }
        twoFactorService.reset(currentRealm.name(), org, userId, callerId, identity.hasRole("realm-owner"));
    }
}
