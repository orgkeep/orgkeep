package org.orgkeep.components.realm.twofactor;

import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponseSchema;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.orgkeep.api.TwoFactorService;
import org.orgkeep.api.model.TwoFactorAllOrganisationsRequest;
import org.orgkeep.api.model.TwoFactorRealmPolicy;
import org.orgkeep.web.CurrentRealm;

/** The realm owner imposes the second factor on every organisation of the realm, present and future. */
@Path("/admin/two-factor")
@RolesAllowed("realm-owner")
@Tag(name = "Two-factor authentication", description = "Second factor required by an organisation for its members")
@RequiredArgsConstructor
public class TwoFactorRealmResource {
    private final TwoFactorService twoFactorService;
    private final CurrentRealm currentRealm;
    private final JsonWebToken jwt;

    @GET
    @Operation(summary = "Get the realm-wide second factor setting")
    @APIResponseSchema(value = TwoFactorRealmPolicy.class, responseCode = "200", responseDescription = "The setting")
    public TwoFactorRealmPolicy get() {
        return twoFactorService.allOrganisations(currentRealm.name());
    }

    @PUT
    @Operation(summary = "Impose, or stop imposing, the second factor on all organisations",
            description = "Turning it on maps the imposition on every organisation, present and future, and ends "
                    + "the sessions of all their members. Turning it off lifts every imposition, including those "
                    + "set organisation by organisation; the org admins' own requirements stay. A large realm makes "
                    + "this a long call. A busy organisation stops it with a 409 naming it: repeat the call, which "
                    + "finishes the job.")
    @APIResponseSchema(value = TwoFactorRealmPolicy.class, responseCode = "200", responseDescription = "The setting after the change")
    @APIResponse(responseCode = "400", description = "The body is missing or has no value")
    @APIResponse(responseCode = "409", description = "Another change is in progress, or an organisation is busy: repeat the call")
    @APIResponse(responseCode = "500", description = "The realm has no two-factor setup (only when turning on)")
    public TwoFactorRealmPolicy set(@Valid @NotNull TwoFactorAllOrganisationsRequest request) {
        return twoFactorService.setAllOrganisations(currentRealm.name(), request.allOrganisations(), jwt.getSubject());
    }
}
