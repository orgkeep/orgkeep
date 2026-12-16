package org.orgkeep.repository.keycloak;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.token.TokenManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A {@code @QuarkusTest} only for its class loader, nothing is injected: the Keycloak admin client class cannot be
 * initialised outside of Quarkus (two providers of its HTTP client are on the class path, Quarkus keeps one).
 * {@link KeycloakAdminAccess#probe()} only wraps a mocked {@link TokenManager}, so what matters is which exception
 * type comes out of each kind of failure (#37, tells a startup retry from a fatal error).
 */
@QuarkusTest
class KeycloakAdminAccessTest {
    private final Keycloak keycloak = mock(Keycloak.class);
    private final TokenManager tokenManager = mock(TokenManager.class);
    private final KeycloakAdminAccess adminAccess = new KeycloakAdminAccess(keycloak);

    @Test
    void connectionFailureIsUnreachable() {
        when(keycloak.tokenManager()).thenReturn(tokenManager);
        when(tokenManager.getAccessToken()).thenThrow(new ProcessingException("connection refused"));

        assertThrows(KeycloakUnreachableException.class, adminAccess::probe);
    }

    @Test
    void serverErrorIsUnreachable() {
        WebApplicationException e = webApplicationException(503);
        when(keycloak.tokenManager()).thenReturn(tokenManager);
        when(tokenManager.getAccessToken()).thenThrow(e);

        assertThrows(KeycloakUnreachableException.class, adminAccess::probe);
    }

    @Test
    void notFoundIsRealmNotFound() {
        WebApplicationException e = webApplicationException(404);
        when(keycloak.tokenManager()).thenReturn(tokenManager);
        when(tokenManager.getAccessToken()).thenThrow(e);

        assertEquals(KeycloakAdminAccess.Probe.REALM_NOT_FOUND, adminAccess.probe());
    }

    @Test
    void unauthorizedIsUnauthorized() {
        WebApplicationException e = webApplicationException(401);
        when(keycloak.tokenManager()).thenReturn(tokenManager);
        when(tokenManager.getAccessToken()).thenThrow(e);

        assertEquals(KeycloakAdminAccess.Probe.UNAUTHORIZED, adminAccess.probe());
    }

    @Test
    void badRequestIsAPlainFailureNotRetried() {
        WebApplicationException e = webApplicationException(400);
        when(keycloak.tokenManager()).thenReturn(tokenManager);
        when(tokenManager.getAccessToken()).thenThrow(e);

        IllegalStateException thrown = assertThrows(IllegalStateException.class, adminAccess::probe);
        assertFalse(thrown instanceof KeycloakUnreachableException, "a 400 must not be retried at startup");
    }

    @Test
    void forbiddenIsAPlainFailureNotRetried() {
        WebApplicationException e = webApplicationException(403);
        when(keycloak.tokenManager()).thenReturn(tokenManager);
        when(tokenManager.getAccessToken()).thenThrow(e);

        IllegalStateException thrown = assertThrows(IllegalStateException.class, adminAccess::probe);
        assertFalse(thrown instanceof KeycloakUnreachableException, "a 403 must not be retried at startup");
    }

    private static WebApplicationException webApplicationException(int status) {
        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(status);
        WebApplicationException e = mock(WebApplicationException.class);
        when(e.getResponse()).thenReturn(response);
        when(e.getMessage()).thenReturn("HTTP " + status);
        return e;
    }
}
