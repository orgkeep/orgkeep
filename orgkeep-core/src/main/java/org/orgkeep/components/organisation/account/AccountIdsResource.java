package org.orgkeep.components.organisation.account;

import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponseSchema;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.orgkeep.api.AccountIdService;
import org.orgkeep.api.model.OrgMember;
import org.orgkeep.api.model.ServiceAccount;
import org.orgkeep.api.model.Slug;
import org.orgkeep.api.model.UpdateAccountIdRequest;
import org.orgkeep.web.CurrentRealm;

/**
 * Account ids set and cleared by the realm owner only: an org admin, whatever the organisation, gets 403. A class
 * of its own under /admin/organisations, like SuspensionsResource: a class at /admin/organisations/{org} would
 * also capture GET /admin/organisations/{org}.
 */
@Path("/admin/organisations/{org}")
@RolesAllowed("realm-owner")
@Tag(name = "Account ids", description = "Account ids set by the realm owner to link a member or a service account to its own account")
@RequiredArgsConstructor
public class AccountIdsResource {
    private final AccountIdService accountIdService;
    private final CurrentRealm currentRealm;

    @PUT
    @Path("/members/{userId}/account-id")
    @Operation(summary = "Set the account id of a member", description = "Creates it or replaces it. Idempotent with the same value.")
    @APIResponseSchema(value = OrgMember.class, responseCode = "200", responseDescription = "The member, up to date")
    @APIResponse(responseCode = "400", description = "Invalid value (space, '/', '\"', a control character, or more than 255 characters)")
    @APIResponse(responseCode = "404", description = "Unknown organisation, or the user is not a person member of this organisation")
    @APIResponse(responseCode = "409", description = "The value is already in use, or a change is in progress (try again later)")
    public OrgMember setMemberAccountId(@PathParam("org") @Slug String org, @PathParam("userId") String userId,
                                        @Valid @NotNull UpdateAccountIdRequest request) {
        return accountIdService.setMemberAccountId(currentRealm.name(), org, userId, request.accountId());
    }

    @DELETE
    @Path("/members/{userId}/account-id")
    @Operation(summary = "Remove the account id of a member", description = "Idempotent: a member without one is unchanged.")
    @APIResponseSchema(value = OrgMember.class, responseCode = "200", responseDescription = "The member, up to date")
    @APIResponse(responseCode = "404", description = "Unknown organisation, or the user is not a person member of this organisation")
    @APIResponse(responseCode = "409", description = "A change is in progress, try again later")
    public OrgMember removeMemberAccountId(@PathParam("org") @Slug String org, @PathParam("userId") String userId) {
        return accountIdService.removeMemberAccountId(currentRealm.name(), org, userId);
    }

    @PUT
    @Path("/service-accounts/{sa}/account-id")
    @Operation(summary = "Set the account id of a service account", description = "Same rules as a member's.")
    @APIResponseSchema(value = ServiceAccount.class, responseCode = "200", responseDescription = "The service account, up to date")
    @APIResponse(responseCode = "400", description = "Invalid name, or invalid value")
    @APIResponse(responseCode = "404", description = "Unknown organisation or service account")
    @APIResponse(responseCode = "409", description = "The value is already in use, or a change is in progress (try again later)")
    public ServiceAccount setServiceAccountAccountId(@PathParam("org") @Slug String org, @PathParam("sa") @Slug String sa,
                                                     @Valid @NotNull UpdateAccountIdRequest request) {
        return accountIdService.setServiceAccountAccountId(currentRealm.name(), org, sa, request.accountId());
    }

    @DELETE
    @Path("/service-accounts/{sa}/account-id")
    @Operation(summary = "Remove the account id of a service account", description = "Same rules as a member's.")
    @APIResponseSchema(value = ServiceAccount.class, responseCode = "200", responseDescription = "The service account, up to date")
    @APIResponse(responseCode = "400", description = "Invalid name")
    @APIResponse(responseCode = "404", description = "Unknown organisation or service account")
    @APIResponse(responseCode = "409", description = "A change is in progress, try again later")
    public ServiceAccount removeServiceAccountAccountId(@PathParam("org") @Slug String org, @PathParam("sa") @Slug String sa) {
        return accountIdService.removeServiceAccountAccountId(currentRealm.name(), org, sa);
    }
}
