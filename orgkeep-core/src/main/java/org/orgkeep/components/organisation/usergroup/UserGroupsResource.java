package org.orgkeep.components.organisation.usergroup;

import org.orgkeep.api.UserGroupService;
import org.orgkeep.api.model.Slug;
import org.orgkeep.api.model.CreateUserGroupRequest;
import org.orgkeep.api.model.TeamMember;
import org.orgkeep.api.model.UserGroup;
import org.orgkeep.web.CurrentRealm;
import org.orgkeep.web.security.OrgPermissions;
import io.quarkus.security.PermissionsAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.jboss.resteasy.reactive.ResponseStatus;

import java.util.List;

/**
 * User groups of an organisation, managed by its own org admins (owners included) and by the realm owner.
 * <p>
 * Every method has an "org" path parameter: OrgPermissions checks that the caller administers that org.
 */
@Path("/organisations/{org}/user-groups")
@PermissionsAllowed(OrgPermissions.ADMINISTER_ORG)
@Tag(name = "Organisation user groups", description = "User groups of an organisation, managed by its org admins")
@SecurityRequirement(name = "SecurityScheme")
@RequiredArgsConstructor
public class UserGroupsResource {
    private final UserGroupService userGroupService;
    private final CurrentRealm currentRealm;

    @GET
    @Operation(summary = "List the user groups of the organisation", description = "With their members.")
    @APIResponse(responseCode = "200", description = "The user groups",
            content = @Content(mediaType = "application/json", schema = @Schema(type = SchemaType.ARRAY, implementation = UserGroup.class)))
    @APIResponse(responseCode = "404", description = "Unknown organisation")
    public List<UserGroup> list(@PathParam("org") @Slug String org){
        return userGroupService.list(currentRealm.name(), org);
    }

    @POST
    @ResponseStatus(201)
    @Operation(summary = "Create a user group", description = "An empty group, granting no product.")
    @APIResponse(responseCode = "201", description = "User group created",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = UserGroup.class)))
    @APIResponse(responseCode = "400", description = "Invalid request")
    @APIResponse(responseCode = "404", description = "Unknown organisation")
    @APIResponse(responseCode = "409", description = "The organisation has a user group with this name, "
            + "or a change is in progress on the organisation or the group")
    public UserGroup create(@PathParam("org") @Slug String org, @Valid @NotNull CreateUserGroupRequest request){
        return userGroupService.create(currentRealm.name(), org, request);
    }

    @DELETE
    @Path("/{group}")
    @Operation(summary = "Delete a user group", description = "Its members lose the products it granted. "
            + "The groups admin and users cannot be deleted.")
    @APIResponse(responseCode = "204", description = "User group deleted")
    @APIResponse(responseCode = "404", description = "Unknown organisation or user group")
    @APIResponse(responseCode = "409", description = "Predefined group (admin, users), "
            + "or a change is in progress on the organisation or the group")
    public void delete(@PathParam("org") @Slug String org, @PathParam("group") @Slug String group){
        userGroupService.delete(currentRealm.name(), org, group);
    }

    // by name, like the service account endpoints
    @PUT
    @Path("/{group}/service-accounts/{sa}")
    @Operation(summary = "Put a service account in a user group",
            description = "The service account gets the products of the group, like a member. A group may hold members "
                    + "and service accounts: they share its pools (see the README).")
    @APIResponse(responseCode = "204", description = "Service account in the group")
    @APIResponse(responseCode = "400", description = "Invalid service account name")
    @APIResponse(responseCode = "404", description = "Unknown organisation, user group or service account of the organisation")
    @APIResponse(responseCode = "409", description = "The groups admin and users take no service account, or a change "
            + "is in progress on the organisation, the group or the service account")
    public void addServiceAccount(@PathParam("org") @Slug String org, @PathParam("group") @Slug String group,
                                  @PathParam("sa") @Slug String sa){
        userGroupService.addServiceAccount(currentRealm.name(), org, group, sa);
    }

    @DELETE
    @Path("/{group}/service-accounts/{sa}")
    @Operation(summary = "Take a service account out of a user group",
            description = "The service account loses the products of the group, unless another group grants them.")
    @APIResponse(responseCode = "204", description = "Service account out of the group")
    @APIResponse(responseCode = "400", description = "Invalid service account name")
    @APIResponse(responseCode = "404", description = "Unknown organisation, user group or service account of the organisation")
    @APIResponse(responseCode = "409", description = "The groups admin and users take no service account, or a change "
            + "is in progress on the organisation, the group or the service account")
    public void removeServiceAccount(@PathParam("org") @Slug String org, @PathParam("group") @Slug String group,
                                     @PathParam("sa") @Slug String sa){
        userGroupService.removeServiceAccount(currentRealm.name(), org, group, sa);
    }

    @GET
    @Path("/{group}/managers")
    @Operation(summary = "List the managers of a user group", description = "Sorted by username. Empty for the groups "
            + "admin and users. Not for the managers themselves.")
    @APIResponse(responseCode = "200", description = "The managers",
            content = @Content(mediaType = "application/json", schema = @Schema(type = SchemaType.ARRAY, implementation = TeamMember.class)))
    @APIResponse(responseCode = "404", description = "Unknown organisation or user group")
    public List<TeamMember> managers(@PathParam("org") @Slug String org, @PathParam("group") @Slug String group){
        return userGroupService.managers(currentRealm.name(), org, group);
    }

    // PUT on the manager mark itself: naming a manager twice is not an error. Only the org admins name managers: the
    // endpoints a manager reaches are in ManagedTeamResource
    @PUT
    @Path("/{group}/managers/{userId}")
    @Operation(summary = "Name a manager of a user group",
            description = "A manager adds members of the organisation to the team and removes them, and reads the team. "
                    + "They change nothing else. They do not have to be in the team. Not for the groups admin and users.")
    @APIResponse(responseCode = "204", description = "Member is a manager of the group")
    @APIResponse(responseCode = "404", description = "Unknown organisation or user group, or not a member of the "
            + "organisation (a service account is not one)")
    @APIResponse(responseCode = "409", description = "The groups admin and users have no manager, or a change is in "
            + "progress on the organisation, the group or the user (try again later)")
    public void addManager(@PathParam("org") @Slug String org, @PathParam("group") @Slug String group,
                           @PathParam("userId") String userId){
        userGroupService.addManager(currentRealm.name(), org, group, userId);
    }

    @DELETE
    @Path("/{group}/managers/{userId}")
    @Operation(summary = "Take a manager away from a user group",
            description = "The user stays in the team if they were in it. Nothing happens if they were not a manager.")
    @APIResponse(responseCode = "204", description = "User is not a manager of the group")
    @APIResponse(responseCode = "404", description = "Unknown organisation or user group")
    @APIResponse(responseCode = "409", description = "The groups admin and users have no manager, or a change is in "
            + "progress on the organisation, the group or the user (try again later)")
    public void removeManager(@PathParam("org") @Slug String org, @PathParam("group") @Slug String group,
                              @PathParam("userId") String userId){
        userGroupService.removeManager(currentRealm.name(), org, group, userId);
    }
}
