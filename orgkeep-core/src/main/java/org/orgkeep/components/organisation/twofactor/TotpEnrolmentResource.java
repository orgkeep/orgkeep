package org.orgkeep.components.organisation.twofactor;

import io.quarkus.security.UnauthorizedException;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponseSchema;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.orgkeep.api.TotpEnrolmentService;
import org.orgkeep.api.model.ConfirmTotpRequest;
import org.orgkeep.api.model.TotpEnrolment;
import org.orgkeep.web.CurrentRealm;

/**
 * Voluntary enrolment of a member's authenticator app, for the realm owner's own backend (its orgkeep-api client),
 * which takes the user id from the "sub" of the member's token. Not under the organisation: the backend may not
 * know it. A member whose organisation requires a second factor enrols on Keycloak's own page, not here.
 */
@Path("/admin/members/{userId}/two-factor/totp")
@RolesAllowed("realm-owner")
@Tag(name = "Two-factor authentication", description = "Second factor required by an organisation for its members")
@RequiredArgsConstructor
public class TotpEnrolmentResource {
    private final TotpEnrolmentService enrolmentService;
    private final CurrentRealm currentRealm;
    private final JsonWebToken jwt;

    @POST
    @Operation(summary = "Start the enrolment of a member's authenticator app",
            description = "Nothing is written. Returns a secret, to send back with the confirmation, and the otpauth "
                    + "URI to show as a QR code.")
    @APIResponseSchema(value = TotpEnrolment.class, responseCode = "200", responseDescription = "The secret and the URI")
    @APIResponse(responseCode = "401", description = "Not authenticated, or a lightweight token")
    @APIResponse(responseCode = "403", description = "Not the realm owner")
    @APIResponse(responseCode = "404", description = "Unknown user, or not a person member of an organisation")
    @APIResponse(responseCode = "409", description = "The organisation requires a second factor, the member already "
            + "has an authenticator (reset it first), or the realm's one-time password policy is not TOTP")
    public TotpEnrolment start(@PathParam("userId") String userId) {
        return enrolmentService.start(currentRealm.name(), userId);
    }

    @PUT
    @Operation(summary = "Confirm the enrolment of a member's authenticator app",
            description = "Checks the code shown by the app against the secret, then stores the credential.")
    @APIResponse(responseCode = "204", description = "Stored")
    @APIResponse(responseCode = "400", description = "Invalid body, or wrong code")
    @APIResponse(responseCode = "401", description = "Not authenticated, or a lightweight token")
    @APIResponse(responseCode = "403", description = "Not the realm owner")
    @APIResponse(responseCode = "404", description = "Unknown user, or not a person member of an organisation")
    @APIResponse(responseCode = "409", description = "As for the start, also when the member got an authenticator "
            + "meanwhile; or a change is in progress (try again later)")
    public void confirm(@PathParam("userId") String userId, @Valid @NotNull ConfirmTotpRequest request) {
        // the "by" of the TwoFactorEnrolled event: a token without sub is refused, as for the reset
        String callerId = jwt.getSubject();
        if (callerId == null || callerId.isBlank()) {
            throw new UnauthorizedException("The token has no subject");
        }
        enrolmentService.confirm(currentRealm.name(), userId, request, callerId);
    }
}
