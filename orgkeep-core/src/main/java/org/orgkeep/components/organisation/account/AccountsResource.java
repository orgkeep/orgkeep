package org.orgkeep.components.organisation.account;

import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponseSchema;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.orgkeep.api.AccountIdService;
import org.orgkeep.api.model.AccountIds;
import org.orgkeep.api.model.AccountLookup;
import org.orgkeep.web.CurrentRealm;

/**
 * Finds the holder of an account id, realm owner only.
 */
@Path("/admin/accounts")
@RolesAllowed("realm-owner")
@Tag(name = "Account ids", description = "Account ids set by the realm owner to link a member or a service account to its own account")
@RequiredArgsConstructor
public class AccountsResource {
    private final AccountIdService accountIdService;
    private final CurrentRealm currentRealm;

    @GET
    @Path("/{accountId}")
    @Operation(summary = "Find the holder of an account id",
            description = "A holder in no organisation answers 404 like an unknown value: Orgkeep clears the "
                    + "account id of a member or a service account when it leaves its organisation.")
    @APIResponseSchema(value = AccountLookup.class, responseCode = "200", responseDescription = "The holder")
    @APIResponse(responseCode = "400", description = "Invalid value")
    @APIResponse(responseCode = "404", description = "No account holds this id, or its holder belongs to no organisation")
    @APIResponse(responseCode = "409", description = "Held by several users (only possible through the console)")
    public AccountLookup lookup(@PathParam("accountId") @NotNull @Size(max = AccountIds.MAX_LENGTH)
                                @Pattern(regexp = AccountIds.VALUE_REGEXP) String accountId) {
        return accountIdService.lookup(currentRealm.name(), accountId);
    }
}
