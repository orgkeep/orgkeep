package org.orgkeep.components.organisation.attribute;

import org.orgkeep.api.OrgAttributeService;
import org.orgkeep.api.model.OrgAttribute;
import org.orgkeep.api.model.OrgAttributes;
import org.orgkeep.api.model.Slug;
import org.orgkeep.api.model.UpdateOrgAttributeRequest;
import org.orgkeep.web.CurrentRealm;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponseSchema;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;

/**
 * Integrator attributes of an organisation (see docs/design/organisations.md), managed by the realm owner only: an
 * org admin can only read the exposed ones (see AttributesResource).
 * <p>
 * Sub path of /admin/organisations declared in its own class, like OrgSeatsResource: a class at
 * /admin/organisations/{org} would also capture GET /admin/organisations/{org}.
 */
@Path("/admin/organisations/{org}/attributes")
@RolesAllowed("realm-owner")
@Tag(name = "Organisation attributes", description = "Integrator attributes of an organisation, set by the realm owner")
@RequiredArgsConstructor
public class OrgAttributesResource {
    private final OrgAttributeService attributeService;
    private final CurrentRealm currentRealm;

    @GET
    @Operation(summary = "List the attributes of the organisation",
            description = "Every integrator attribute, sorted by key, with whether it is exposed in the tokens of "
                    + "the organisation's members and service accounts.")
    @APIResponse(responseCode = "200", description = "The attributes, sorted by key")
    @APIResponse(responseCode = "404", description = "Unknown organisation")
    public List<OrgAttribute> list(@PathParam("org") @Slug String org) {
        return attributeService.list(currentRealm.name(), org);
    }

    @PUT
    @Path("/{key}")
    @Operation(summary = "Set an attribute of the organisation", description = "Creates it or replaces its value.")
    @APIResponseSchema(value = OrgAttribute.class, responseCode = "200", responseDescription = "The attribute")
    @APIResponse(responseCode = "400", description = "Invalid key or value")
    @APIResponse(responseCode = "404", description = "Unknown organisation")
    @APIResponse(responseCode = "409", description = "The organisation already has 20 attributes (key not already "
            + "present), or a change is in progress")
    public OrgAttribute set(@PathParam("org") @Slug String org,
                            @PathParam("key") @NotNull @Size(max = OrgAttributes.MAX_KEY_LENGTH)
                            @Pattern(regexp = OrgAttributes.KEY_REGEXP) String key,
                            @Valid @NotNull UpdateOrgAttributeRequest request) {
        return attributeService.set(currentRealm.name(), org, key, request.value());
    }

    // void return type: Quarkus REST answers 204 No Content
    @DELETE
    @Path("/{key}")
    @Operation(summary = "Remove an attribute of the organisation", description = "Idempotent: an absent key is not an error.")
    @APIResponse(responseCode = "204", description = "Attribute removed")
    @APIResponse(responseCode = "400", description = "Invalid key")
    @APIResponse(responseCode = "404", description = "Unknown organisation")
    @APIResponse(responseCode = "409", description = "A change is in progress")
    public void remove(@PathParam("org") @Slug String org,
                        @PathParam("key") @NotNull @Size(max = OrgAttributes.MAX_KEY_LENGTH)
                        @Pattern(regexp = OrgAttributes.KEY_REGEXP) String key) {
        attributeService.remove(currentRealm.name(), org, key);
    }
}
