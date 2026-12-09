package org.orgkeep.components.catalog.product;

import org.orgkeep.api.ProductService;
import org.orgkeep.api.model.Slug;
import org.orgkeep.api.model.AssignProductRequest;
import org.orgkeep.api.model.OrgProduct;
import org.orgkeep.web.CurrentRealm;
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

/**
 * Assignment of the products of a catalog to an organisation, with what it negotiated, managed by the realm owner.
 */
@Path("/admin/organisations/{org}/catalogs/{catalog}/products/{product}")
@RolesAllowed("realm-owner")
@Tag(name = "Organisation products", description = "Products assigned to an organisation, managed by the realm owner")
@RequiredArgsConstructor
public class OrgCatalogsResource {
    private final ProductService productService;
    private final CurrentRealm currentRealm;

    // PUT rather than POST: assigning again replaces what the org negotiated
    @PUT
    @Operation(summary = "Assign a product",
            description = "Assigns the product to the organisation with the features it bought, its quotas and parameters, "
                    + "or replaces them if the product is already assigned. A simple product takes a quota and its cycle; "
                    + "a product with metered features takes no quota of product but one quota per metered feature bought "
                    + "(featureQuotas), and at least one feature bought. Each quota of the organisation has a rule when it is "
                    + "full, 'limit' (next to the quota of the product, or in each entry of featureQuotas, never at the top "
                    + "level of a metered product): HARD (the default) refuses the call past the quota; SOFT is postpaid, "
                    + "the call goes through, the overage is unlimited and the API of the realm owner records it, to warn or "
                    + "bill. Orgkeep counts nothing: both rules travel in the token with the quota. The quotas of the teams "
                    + "are always hard. The first assignment of a product that replaces another one (see 'replaces' at its "
                    + "creation) to an organisation that has the replaced product also carries over the teams: those giving "
                    + "the replaced product give this one, with the features the organisation bought for it and their quotas "
                    + "of team when both products are of the same kind. Assign the new product before unassigning the old one.")
    @APIResponseSchema(value = OrgProduct.class, responseCode = "200", responseDescription = "Product assigned")
    @APIResponse(responseCode = "400", description = "Invalid request, unknown bought feature, quotas that do not fit the kind of the product, or parameters that do not fit the schema")
    @APIResponse(responseCode = "404", description = "Unknown organisation, catalog or product")
    @APIResponse(responseCode = "409", description = "A change is in progress on the organisation, try again later, "
            + "or the product was assigned to the organisation by another call meanwhile")
    public OrgProduct assign(@PathParam("org") @Slug String org, @PathParam("catalog") @Slug String catalog,
                             @PathParam("product") @Slug String product, @Valid @NotNull AssignProductRequest request){
        return productService.assign(currentRealm.name(), org, catalog, product, request);
    }

    @DELETE
    @Operation(summary = "Unassign a product", description = "The members of the organisation lose the product.")
    @APIResponse(responseCode = "204", description = "Product unassigned")
    @APIResponse(responseCode = "404", description = "Unknown organisation or product not assigned")
    @APIResponse(responseCode = "409", description = "A change is in progress on the organisation, try again later")
    public void unassign(@PathParam("org") @Slug String org, @PathParam("catalog") @Slug String catalog,
                         @PathParam("product") @Slug String product){
        productService.unassign(currentRealm.name(), org, catalog, product);
    }
}
