package org.orgkeep.components.organisation.usergroup;

import org.orgkeep.api.UserGroupService;
import org.orgkeep.api.model.Page;
import org.orgkeep.api.model.Slug;
import org.orgkeep.api.model.TeamMember;
import org.orgkeep.api.model.UserGroup;
import org.orgkeep.web.CurrentRealm;
import org.orgkeep.web.security.OrgPermissions;
import io.quarkus.security.PermissionsAllowed;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;

/**
 * What the managers of a team may do on it, besides the org admins (owners included) and the realm owner: read the
 * team, list its members, search the members of the org to add, add and remove a member.
 * <p>
 * Every method has "org" and "group" path parameters: OrgPermissions.MANAGE_TEAM checks that the caller administers
 * the org or manages this very team. A manager of another team, or of the same team name in another org, gets 403.
 * Everything else about a team (its list, its products, its roles, its service accounts, its managers) stays in the
 * resources guarded by ADMINISTER_ORG.
 */
@Path("/organisations/{org}/user-groups/{group}")
@PermissionsAllowed(OrgPermissions.MANAGE_TEAM)
@Tag(name = "Organisation user groups", description = "User groups of an organisation, managed by its org admins")
@SecurityRequirement(name = "SecurityScheme")
@RequiredArgsConstructor
public class ManagedTeamResource {
    private final UserGroupService userGroupService;
    private final CurrentRealm currentRealm;

    @GET
    @Operation(summary = "Read a user group", description = "With its members, its managers and what it gives "
            + "(read-only for a manager).")
    @APIResponse(responseCode = "200", description = "The user group",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = UserGroup.class)))
    @APIResponse(responseCode = "404", description = "Unknown organisation or user group")
    public UserGroup get(@PathParam("org") @Slug String org, @PathParam("group") @Slug String group) {
        return userGroupService.get(currentRealm.name(), org, group);
    }

    @GET
    @Path("/members")
    @Operation(summary = "List the people in a user group", description = "Sorted by username. Service accounts are left out.")
    @APIResponse(responseCode = "200", description = "The people in the group",
            content = @Content(mediaType = "application/json", schema = @Schema(type = SchemaType.ARRAY, implementation = TeamMember.class)))
    @APIResponse(responseCode = "404", description = "Unknown organisation or user group")
    public List<TeamMember> members(@PathParam("org") @Slug String org, @PathParam("group") @Slug String group) {
        return userGroupService.members(currentRealm.name(), org, group);
    }

    @GET
    @Path("/candidates")
    @Operation(summary = "Search the members of the organisation who are not in a user group",
            description = "Paginated, sorted by username. The search (username, email or first name) is required.")
    @APIResponse(responseCode = "200", description = "A page of the members matching the search who are not in the group")
    @APIResponse(responseCode = "400", description = "No search")
    @APIResponse(responseCode = "404", description = "Unknown organisation or user group")
    public Page<TeamMember> candidates(@PathParam("org") @Slug String org, @PathParam("group") @Slug String group,
                                       @QueryParam("search") String search,
                                       @QueryParam("first") @DefaultValue("0") @Min(0) int first,
                                       @QueryParam("max") @DefaultValue("20") @Min(1) @Max(100) int max) {
        return userGroupService.candidates(currentRealm.name(), org, group, search, first, max);
    }

    // PUT on the membership itself: putting a member twice in a group is not an error
    @PUT
    @Path("/members/{userId}")
    @Operation(summary = "Put a member in a user group",
            description = "The member gets the products of the group. In the group admin, the member becomes org admin.")
    @APIResponse(responseCode = "204", description = "Member in the group")
    @APIResponse(responseCode = "404", description = "Unknown organisation or user group, or not a member of the organisation")
    @APIResponse(responseCode = "409", description = "A change is in progress on the organisation, the group or "
            + "the user, try again later")
    public void addMember(@PathParam("org") @Slug String org, @PathParam("group") @Slug String group,
                          @PathParam("userId") String userId) {
        userGroupService.addMember(currentRealm.name(), org, group, userId);
    }

    @DELETE
    @Path("/members/{userId}")
    @Operation(summary = "Take a member out of a user group",
            description = "The member loses the products of the group, unless another group grants them.")
    @APIResponse(responseCode = "204", description = "Member out of the group")
    @APIResponse(responseCode = "404", description = "Unknown organisation or user group")
    @APIResponse(responseCode = "409", description = "Group users: every member stays in it, or a change is in "
            + "progress on the organisation, the group or the user (try again later)")
    public void removeMember(@PathParam("org") @Slug String org, @PathParam("group") @Slug String group,
                             @PathParam("userId") String userId) {
        userGroupService.removeMember(currentRealm.name(), org, group, userId);
    }
}
