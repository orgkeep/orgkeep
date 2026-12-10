package org.orgkeep.components.catalog.product;

import org.orgkeep.api.ProductService;
import org.orgkeep.api.model.Slug;
import org.orgkeep.api.model.CreateProductRequest;
import org.orgkeep.api.model.Product;
import org.orgkeep.api.model.UpdateFeatureRequest;
import org.orgkeep.api.model.UpdateProductRequest;
import org.orgkeep.web.CurrentRealm;
import jakarta.annotation.security.RolesAllowed;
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
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponseSchema;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.jboss.resteasy.reactive.ResponseStatus;

import java.util.List;

/**
 * Products of a catalog, managed by the realm owner.
 * <p>
 * Sub path of /admin/catalogs declared in its own class: JAX-RS picks the class with the most specific path.
 */
@Path("/admin/catalogs/{catalog}/products")
@RolesAllowed("realm-owner")
@Tag(name = "Products", description = "Products of a catalog, with their features and parameters, managed by the realm owner")
@RequiredArgsConstructor
public class ProductsResource {
    private final ProductService productService;
    private final CurrentRealm currentRealm;

    @POST
    @ResponseStatus(201)
    @Operation(summary = "Create a product",
            description = "Adds the product and its features to the catalog client, and the claims of its quotas and parameters to the scope of the catalog. "
                    + "'replaces' (optional) names the product of the catalog this one is a new version of, set here only.")
    @APIResponse(responseCode = "201", description = "Product created",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = Product.class)))
    @APIResponse(responseCode = "400", description = "Invalid request, inconsistent parameter schema, or 'replaces' is not a product of the catalog")
    @APIResponse(responseCode = "404", description = "Unknown catalog")
    @APIResponse(responseCode = "409", description = "A product or a catalog role already has this name")
    public Product create(@PathParam("catalog") @Slug String catalog, @Valid @NotNull CreateProductRequest request){
        return productService.create(currentRealm.name(), catalog, request);
    }

    @GET
    @Operation(summary = "List the products of the catalog", description = "Sorted by name, with the number of organisations each is assigned to.")
    @APIResponse(responseCode = "200", description = "The products",
            content = @Content(mediaType = "application/json", schema = @Schema(type = SchemaType.ARRAY, implementation = Product.class)))
    @APIResponse(responseCode = "404", description = "Unknown catalog")
    public List<Product> list(@PathParam("catalog") @Slug String catalog){
        return productService.list(currentRealm.name(), catalog);
    }

    @GET
    @Path("/{product}")
    @Operation(summary = "Get a product")
    @APIResponseSchema(value = Product.class, responseCode = "200", responseDescription = "The product")
    @APIResponse(responseCode = "404", description = "Unknown catalog or product")
    public Product get(@PathParam("catalog") @Slug String catalog, @PathParam("product") @Slug String product){
        return productService.get(currentRealm.name(), catalog, product);
    }

    @PUT
    @Path("/{product}")
    @Operation(summary = "Update a product",
            description = "Replaces its display name, description and parameter schema. The values of the organisations follow: "
                    + "a removed parameter is removed, a new one gets its default.")
    @APIResponseSchema(value = Product.class, responseCode = "200", responseDescription = "Product updated")
    @APIResponse(responseCode = "400", description = "Inconsistent schema, or a schema the values of an organisation do not fit")
    @APIResponse(responseCode = "404", description = "Unknown catalog or product")
    @APIResponse(responseCode = "409", description = "A change was in progress on some organisations, which were skipped: "
            + "repeat the call")
    public Product update(@PathParam("catalog") @Slug String catalog, @PathParam("product") @Slug String product,
                          @Valid @NotNull UpdateProductRequest request){
        return productService.update(currentRealm.name(), catalog, product, request);
    }

    @DELETE
    @Path("/{product}")
    @Operation(summary = "Delete a product", description = "With its features. Refused while the product is assigned to an organisation.")
    @APIResponse(responseCode = "204", description = "Product deleted")
    @APIResponse(responseCode = "404", description = "Unknown catalog or product")
    @APIResponse(responseCode = "409", description = "The product is still assigned to an organisation")
    public void delete(@PathParam("catalog") @Slug String catalog, @PathParam("product") @Slug String product){
        productService.delete(currentRealm.name(), catalog, product);
    }

    // PUT: creates the feature, or updates its display name
    @PUT
    @Path("/{product}/features/{feature}")
    @Operation(summary = "Add or update a feature of the product",
            description = "In the tokens: \"<product>:<feature>\" in resource_access.<catalog>.roles, for the users of the organisations that bought it. "
                    + "\"metered\" (the org buys it with a quota) is only read when the feature is created.")
    @APIResponseSchema(value = Product.class, responseCode = "200", responseDescription = "The product, with its features")
    @APIResponse(responseCode = "400", description = "Invalid feature name")
    @APIResponse(responseCode = "404", description = "Unknown catalog or product")
    @APIResponse(responseCode = "409", description = "Another \"metered\" for an existing feature, or a first metered feature on a product assigned to organisations (the latter has \"code\": \"product-kind-locked\")")
    public Product putFeature(@PathParam("catalog") @Slug String catalog, @PathParam("product") @Slug String product,
                              @PathParam("feature") @Slug String feature, @Valid UpdateFeatureRequest request){
        return productService.putFeature(currentRealm.name(), catalog, product, feature, request);
    }

    @DELETE
    @Path("/{product}/features/{feature}")
    @Operation(summary = "Remove a feature of the product", description = "The organisations that bought it lose it.")
    @APIResponseSchema(value = Product.class, responseCode = "200", responseDescription = "The product, with its features")
    @APIResponse(responseCode = "404", description = "Unknown catalog, product or feature")
    @APIResponse(responseCode = "409", description = "A metered feature bought by an organisation, the last metered feature of an assigned product "
            + "(\"code\": \"product-kind-locked\"), or a change in progress on some organisations (the feature is kept: repeat the call)")
    public Product deleteFeature(@PathParam("catalog") @Slug String catalog, @PathParam("product") @Slug String product,
                                 @PathParam("feature") @Slug String feature){
        return productService.deleteFeature(currentRealm.name(), catalog, product, feature);
    }
}
