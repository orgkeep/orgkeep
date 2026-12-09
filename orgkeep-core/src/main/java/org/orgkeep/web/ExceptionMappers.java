package org.orgkeep.web;

import org.orgkeep.api.exceptions.AlreadyExistsException;
import org.orgkeep.api.exceptions.InvalidRequestException;
import org.orgkeep.api.exceptions.OperationNotAllowedException;
import org.orgkeep.api.exceptions.ProductKindLockedException;
import org.orgkeep.api.exceptions.ResourceBusyException;
import org.orgkeep.api.exceptions.ResourceNotFoundException;
import org.orgkeep.api.exceptions.TwoFactorNotSetUpException;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.ws.rs.core.Response;
import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

/**
 * Turns the business exceptions of the api package into HTTP statuses.
 * Declared outside of any resource class, these @ServerExceptionMapper methods apply to all resources
 * (the Quarkus REST counterpart of a Spring @ControllerAdvice).
 */
public class ExceptionMappers {

    @ServerExceptionMapper
    public RestResponse<ErrorResponse> mapNotFound(ResourceNotFoundException e) {
        return RestResponse.status(Response.Status.NOT_FOUND, new ErrorResponse(e.getMessage()));
    }

    @ServerExceptionMapper
    public RestResponse<ErrorResponse> mapAlreadyExists(AlreadyExistsException e) {
        return RestResponse.status(Response.Status.CONFLICT, new ErrorResponse(e.getMessage()));
    }

    @ServerExceptionMapper
    public RestResponse<ErrorResponse> mapNotAllowed(OperationNotAllowedException e) {
        return RestResponse.status(Response.Status.CONFLICT, new ErrorResponse(e.getMessage()));
    }

    // more specific than OperationNotAllowedException: Quarkus picks this one for a ProductKindLockedException
    @ServerExceptionMapper
    public RestResponse<ErrorResponse> mapProductKindLocked(ProductKindLockedException e) {
        return RestResponse.status(Response.Status.CONFLICT,
                new ErrorResponse(e.getMessage(), ProductKindLockedException.CODE));
    }

    @ServerExceptionMapper
    public RestResponse<ErrorResponse> mapResourceBusy(ResourceBusyException e) {
        return RestResponse.status(Response.Status.CONFLICT, new ErrorResponse(e.getMessage()));
    }

    @ServerExceptionMapper
    public RestResponse<ErrorResponse> mapInvalidRequest(InvalidRequestException e) {
        return RestResponse.status(Response.Status.BAD_REQUEST, new ErrorResponse(e.getMessage()));
    }

    @ServerExceptionMapper
    public RestResponse<ErrorResponse> mapTwoFactorNotSetUp(TwoFactorNotSetUpException e) {
        return RestResponse.status(Response.Status.INTERNAL_SERVER_ERROR, new ErrorResponse(e.getMessage()));
    }

    /**
     * The body of every error: {"message": "..."}, plus a machine-readable "code" for the few errors a client must tell
     * apart from the others of the same status (omitted when null, so the other bodies are unchanged).
     */
    public record ErrorResponse(String message, @JsonInclude(JsonInclude.Include.NON_NULL) String code) {
        public ErrorResponse(String message) {
            this(message, null);
        }
    }
}
