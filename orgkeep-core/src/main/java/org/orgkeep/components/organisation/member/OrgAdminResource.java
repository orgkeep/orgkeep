package org.orgkeep.components.organisation.member;

import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.model.Slug;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.MemberLockout;
import org.orgkeep.api.model.OrgMember;
import org.orgkeep.api.model.Page;
import org.orgkeep.api.model.UpdateMemberStatusRequest;
import org.orgkeep.components.organisation.suspension.SuspensionViews;
import org.orgkeep.web.CurrentRealm;
import org.orgkeep.web.security.OrgPermissions;
import io.quarkus.security.PermissionsAllowed;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import io.quarkus.security.UnauthorizedException;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import lombok.RequiredArgsConstructor;
import org.orgkeep.web.openapi.PageSchemas;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponseSchema;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.jboss.resteasy.reactive.ResponseStatus;

/**
 * Management of an organisation by its own org admins.
 * <p>
 * Every method has an "org" path parameter: OrgPermissions checks that the caller administers that org.
 */
@Path("/organisations/{org}/members")
@PermissionsAllowed(OrgPermissions.ADMINISTER_ORG)
@Tag(name = "Organisation members", description = "Members of an organisation, managed by its org admins")
// added automatically for @RolesAllowed, declared explicitly here for @PermissionsAllowed
// ("SecurityScheme" is the default name of the scheme set by quarkus.smallrye-openapi.security-scheme)
@SecurityRequirement(name = "SecurityScheme")
@RequiredArgsConstructor
public class OrgAdminResource {
    private final OrgMemberService memberService;
    private final CurrentRealm currentRealm;
    // a client proxy of a request scoped bean: each call reads the token of the current request
    private final JsonWebToken jwt;
    // a normal-scoped bean, resolved per request: safe to inject here, never copied into a field
    private final SecurityIdentity identity;

    @GET
    @Operation(summary = "List the members of the organisation",
            description = "Paginated. Without search or team: the owners, then the members of the default group "
                    + "users. With search: every member whose username, email or first name matches. With team: "
                    + "the members of this user group (admin and users accepted). search and team cannot be "
                    + "combined. Never a service account.")
    @APIResponse(responseCode = "200", description = "A page of members",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = PageSchemas.OrgMemberPage.class)))
    @APIResponse(responseCode = "400", description = "search and team are both given")
    @APIResponse(responseCode = "404", description = "Unknown organisation, or unknown team")
    public Page<OrgMember> list(@PathParam("org") @Slug String org,
                                @QueryParam("search") String search,
                                @QueryParam("team") @Slug String team,
                                @QueryParam("first") @DefaultValue("0") @Min(0) int first,
                                @QueryParam("max") @DefaultValue("100") @Min(1) @Max(100) int max){
        Page<OrgMember> page = memberService.list(currentRealm.name(), org, search, team, first, max);
        boolean realmOwner = identity.hasRole("realm-owner");
        return new Page<>(page.items().stream().map(member -> SuspensionViews.forCaller(member, realmOwner)).toList(),
                page.total());
    }

    @POST
    @ResponseStatus(201)
    @Operation(summary = "Add a member",
            description = "Reuses the user with this email or creates it, then adds it to the organisation "
                    + "and to its default group user-groups/users (role org-user). First and last name are required, "
                    + "an existing user keeps their own. If the organisation is disabled while the member is being "
                    + "added: either the member was disabled with it (201, the member is disabled and comes back "
                    + "when the organisation is enabled again), or the call answers 409 and the user is not a member. "
                    + "A user created by a refused call is kept and still gets the invitation email.")
    @APIResponse(responseCode = "201", description = "Member added",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = OrgMember.class)))
    @APIResponse(responseCode = "400", description = "Invalid request")
    @APIResponse(responseCode = "404", description = "Unknown organisation")
    @APIResponse(responseCode = "409", description = "The user is already a member, cannot be added to this "
            + "organisation, the organisation is disabled, or a change is in progress on it (try again later)")
    public OrgMember add(@PathParam("org") @Slug String org, @Valid @NotNull AddMemberRequest request){
        OrgMember added = memberService.add(currentRealm.name(), org, request);
        return SuspensionViews.forCaller(added, identity.hasRole("realm-owner"));
    }

    @DELETE
    @Path("/{userId}")
    @Operation(summary = "Remove a member",
            description = "Removes the user from the organisation, its groups and its roles. The user itself is kept. "
                    + "A member disabled with its disabled organisation is enabled again: it belongs to no "
                    + "organisation any more.")
    @APIResponse(responseCode = "204", description = "Member removed")
    @APIResponse(responseCode = "404", description = "Unknown organisation or not a member")
    @APIResponse(responseCode = "409", description = "The user is an owner of the organisation, or a change is in "
            + "progress on it (try again later)")
    public void remove(@PathParam("org") @Slug String org, @PathParam("userId") String userId){
        memberService.remove(currentRealm.name(), org, userId);
    }

    @PUT
    @Path("/{userId}/enabled")
    @Operation(summary = "Disable or enable a member",
            description = "Disabling a member also closes their sessions: their refresh tokens stop working, an access "
                    + "token already issued stays valid until it expires (token introspection sees the member as "
                    + "inactive at once). Calling it again with the same value changes nothing. Refused (409): on "
                    + "oneself, on an owner of the organisation (another org admin may be disabled), on a privileged "
                    + "account, while the organisation is disabled or being enabled again (both directions), while "
                    + "another change is in progress on it. A member disabled here stays disabled when the "
                    + "organisation is disabled then enabled again. Removing a disabled member leaves them disabled; "
                    + "adding them to an organisation, or making them its owner, enables them again. Known limit: a "
                    + "user disabled by the realm owner in the Keycloak console looks the same, and can be enabled "
                    + "again here; Orgkeep assumes nobody edits users through the console.")
    @APIResponseSchema(value = OrgMember.class, responseCode = "200", responseDescription = "The member, up to date")
    @APIResponse(responseCode = "400", description = "Invalid request")
    @APIResponse(responseCode = "401", description = "Not authenticated, or the token has no subject")
    @APIResponse(responseCode = "404", description = "Unknown organisation or not a member")
    @APIResponse(responseCode = "409", description = "The member is the caller, an owner, or a privileged user; the "
            + "organisation is disabled or still being enabled; the member is suspended by the realm owner and "
            + "enabled is true; or a change is in progress (try again later)")
    public OrgMember setEnabled(@PathParam("org") @Slug String org, @PathParam("userId") String userId,
                                @Valid @NotNull UpdateMemberStatusRequest request){
        // The injected JsonWebToken is the token of the call (the access token of a bearer call, the ID token of a
        // dashboard session), a request scoped proxy: read here, on the thread of the request, never kept in a field.
        // Every token the core accepts has a sub (SubjectInTokensTest; an ID token always has one): a
        // lightweight one, which has none, is already refused by LightweightTokenFilter. Without it the caller
        // cannot be told from the member (the check on oneself), so the call is refused.
        String callerId = jwt.getSubject();
        if (callerId == null || callerId.isBlank()) {
            throw new UnauthorizedException("The token has no subject");
        }
        OrgMember result = memberService.setEnabled(currentRealm.name(), org, userId, request.enabled(), callerId);
        return SuspensionViews.forCaller(result, identity.hasRole("realm-owner"));
    }

    @POST
    @Path("/{userId}/invitation")
    @Operation(summary = "Send the invitation again",
            description = "Emails the member a new link to choose a password, for a member who has none yet "
                    + "(invitationPending): expired link, or SMTP server configured after the member was added.")
    @APIResponse(responseCode = "204", description = "Invitation sent")
    @APIResponse(responseCode = "404", description = "Unknown organisation or not a member")
    @APIResponse(responseCode = "409", description = "The member already has a password, or the realm has no SMTP server")
    public void resendInvitation(@PathParam("org") @Slug String org, @PathParam("userId") String userId){
        memberService.resendInvitation(currentRealm.name(), org, userId);
    }

    @GET
    @Path("/{userId}/lockout")
    @Operation(summary = "Whether the member is locked out",
            description = "Whether Keycloak currently refuses the member's logins after repeated failed attempts "
                    + "(temporary or permanent lockout). The account itself (enabled) is not changed by a lock. "
                    + "The member can also unlock themselves with \"Forgot password?\" on the login page.")
    @APIResponseSchema(value = MemberLockout.class, responseCode = "200", responseDescription = "Lockout status")
    @APIResponse(responseCode = "404", description = "Unknown organisation, not a member of this organisation, or a service account")
    public MemberLockout lockout(@PathParam("org") @Slug String org, @PathParam("userId") String userId){
        return memberService.lockout(currentRealm.name(), org, userId);
    }

    @DELETE
    @Path("/{userId}/lockout")
    @Operation(summary = "Unlock a member",
            description = "Lets the member try to log in again at once, by clearing the login failures Keycloak "
                    + "recorded. Never enables a disabled or suspended account: unlocking only gives back the "
                    + "right to try a password. Idempotent: a member who is not locked out answers 204 too.")
    @APIResponse(responseCode = "204", description = "Unlocked")
    @APIResponse(responseCode = "404", description = "Unknown organisation, not a member of this organisation, or a service account")
    @APIResponse(responseCode = "409", description = "A change is in progress on the organisation or the member (try again later)")
    public void unlock(@PathParam("org") @Slug String org, @PathParam("userId") String userId){
        memberService.unlock(currentRealm.name(), org, userId);
    }
}
