package org.orgkeep.components.realm.attribute;

import org.orgkeep.api.ExposedAttributeService;
import org.orgkeep.api.model.ExposedAttributes;
import org.orgkeep.api.model.UpdateExposedAttributesRequest;
import org.orgkeep.web.CurrentRealm;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponseSchema;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.LinkedHashSet;

/**
 * Integrator attribute keys exposed, realm-wide, in the tokens of every organisation's members and service
 * accounts (see docs/design/organisations.md), managed by the realm owner only.
 */
@Path("/admin/exposed-attributes")
@RolesAllowed("realm-owner")
@Tag(name = "Exposed attributes", description = "Integrator attribute keys exposed in every organisation's tokens")
@RequiredArgsConstructor
public class ExposedAttributesResource {
    private final ExposedAttributeService exposedAttributeService;
    private final CurrentRealm currentRealm;

    @GET
    @Operation(summary = "List the exposed attribute keys")
    @APIResponseSchema(value = ExposedAttributes.class, responseCode = "200", responseDescription = "The exposed keys")
    public ExposedAttributes get() {
        return exposedAttributeService.get(currentRealm.name());
    }

    @PUT
    @Operation(summary = "Replace the exposed attribute keys",
            description = "Realm-wide, for every organisation: a key with a value on an org then appears in the "
                    + "tokens of its members and service accounts, claim \"org.<key>\" (not in lightweight "
                    + "tokens). Up to 10 keys.")
    @APIResponseSchema(value = ExposedAttributes.class, responseCode = "200", responseDescription = "The exposed keys")
    @APIResponse(responseCode = "400", description = "An invalid key")
    @APIResponse(responseCode = "409", description = "More than 10 keys, or a change is in progress")
    public ExposedAttributes update(@Valid @NotNull UpdateExposedAttributesRequest request) {
        return exposedAttributeService.update(currentRealm.name(), new LinkedHashSet<>(request.keys()));
    }
}
