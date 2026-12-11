package org.orgkeep.components.organisation;

import org.orgkeep.api.OrgService;
import org.orgkeep.api.model.Slug;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateOrgResponse;
import org.orgkeep.api.model.OrgDetails;
import org.orgkeep.api.model.OrgSummary;
import org.orgkeep.api.model.Page;
import org.orgkeep.api.model.UpdateOrgStatusRequest;
import org.orgkeep.web.CurrentRealm;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.UriInfo;
import lombok.RequiredArgsConstructor;
import org.orgkeep.web.openapi.PageSchemas;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponseSchema;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.jboss.resteasy.reactive.ResponseStatus;
import org.jboss.resteasy.reactive.RestResponse;

import java.net.URI;
import java.util.List;

/**
 * Management of the organisations of the realm, by the realm owner.
 */
@Path("/admin/organisations")
@RolesAllowed("realm-owner")
@Tag(name = "Organisations", description = "Organisations of the realm, managed by the realm owner")
@RequiredArgsConstructor
public class OrganisationsResource {
    private final OrgService orgService;
    private final CurrentRealm currentRealm;

    // @Valid triggers Bean Validation on the body: a violation answers 400 before the method runs
    @POST
    @ResponseStatus(201)
    @Operation(summary = "Create an organisation",
            description = "Creates the organisation, its client org-{name} with the org roles, its group tree "
                    + "and, if an owner email is given, makes that user its owner.")
    @APIResponse(responseCode = "201", description = "Organisation created",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = CreateOrgResponse.class)))
    @APIResponse(responseCode = "400", description = "Invalid request")
    @APIResponse(responseCode = "409", description = "An organisation or a client with this name already exists, "
            + "the existing user given as owner cannot be added to this organisation, "
            + "or a change is in progress on an organisation of this name (try again later)")
    public CreateOrgResponse create(@Valid @NotNull CreateOrgRequest request){
        return orgService.create(currentRealm.name(), request);
    }

    @GET
    @Operation(summary = "List organisations",
            description = "Paginated, optionally filtered on the name, on an assigned product (catalog and product "
                    + "together, or a catalog alone (any of its products), or a product alone, in any catalog), and "
                    + "on integrator attributes (repeatable attribute=key:value, AND; cannot be combined with "
                    + "search). An unknown catalog or product gives an empty list. The total counts every "
                    + "organisation matching the filters, whatever first and max.")
    @APIResponse(responseCode = "200", description = "A page of organisations",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = PageSchemas.OrgSummaryPage.class)))
    @APIResponse(responseCode = "400", description = "Invalid paging, or a malformed 'attribute' parameter "
            + "combined with 'search'")
    public Page<OrgSummary> list(@QueryParam("search") String search,
                                 @QueryParam("catalog") String catalog,
                                 @QueryParam("product") String product,
                                 @QueryParam("attribute") List<String> attributes,
                                 @QueryParam("first") @DefaultValue("0") @Min(0) int first,
                                 @QueryParam("max") @DefaultValue("100") @Min(1) @Max(100) int max){
        return orgService.list(currentRealm.name(), search, catalog, product, attributes, first, max);
    }

    @GET
    @Path("/{org}")
    @Operation(summary = "Get an organisation", description = "With its client, root group and owners.")
    @APIResponseSchema(value = OrgDetails.class, responseCode = "200", responseDescription = "The organisation")
    @APIResponse(responseCode = "404", description = "Unknown organisation")
    public OrgDetails get(@PathParam("org") @Slug String org){
        return orgService.get(currentRealm.name(), org);
    }

    @PUT
    @Path("/{org}/enabled")
    @Operation(summary = "Enable or disable an organisation",
            description = "Records the operation and answers 202 at once: it runs in the background, follow "
                    + "'operation' on GET organisation (it becomes null when done). The organisation's 'enabled' is "
                    + "already the target. Disabling also disables its enabled members and ends their sessions: they "
                    + "can no longer log in (an access token already issued lives until it expires). A privileged "
                    + "member (a realm role realm-owner, realm-admin or realm-user, or any role of the "
                    + "realm-management client) is never disabled. Enabling enables again only the members it "
                    + "disabled. Members cannot be added while it is disabled. After a failure (operation.failed), "
                    + "a call with either target starts a new operation.")
    @APIResponse(responseCode = "202", description = "The operation is recorded, with a Location header to the "
            + "organisation",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = OrgDetails.class)))
    @APIResponse(responseCode = "404", description = "Unknown organisation")
    @APIResponse(responseCode = "409", description = "A change is in progress on the organisation, or it is "
            + "already being enabled or disabled: try again later")
    public RestResponse<OrgDetails> setEnabled(@PathParam("org") @Slug String org,
                                               @Valid @NotNull UpdateOrgStatusRequest request,
                                               @Context UriInfo uriInfo){
        OrgDetails details = orgService.setEnabled(currentRealm.name(), org, request.enabled());
        URI location = uriInfo.getBaseUriBuilder().path(OrganisationsResource.class).path(org).build();
        return RestResponse.ResponseBuilder.create(RestResponse.Status.ACCEPTED, details).location(location).build();
    }

    // void return type: Quarkus REST answers 204 No Content
    @DELETE
    @Path("/{org}")
    @Operation(summary = "Delete an organisation", description = "Also deletes its client and group tree. Users are kept.")
    @APIResponse(responseCode = "204", description = "Organisation deleted")
    @APIResponse(responseCode = "404", description = "Unknown organisation")
    @APIResponse(responseCode = "409", description = "A change is in progress on the organisation, try again later")
    public void delete(@PathParam("org") @Slug String org){
        orgService.delete(currentRealm.name(), org);
    }
}
