package org.orgkeep.repository.keycloak;

import lombok.RequiredArgsConstructor;
import jakarta.enterprise.context.ApplicationScoped;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.AuthenticationManagementResource;
import org.keycloak.representations.idm.AuthenticationExecutionInfoRepresentation;
import org.keycloak.representations.idm.AuthenticatorConfigRepresentation;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Authentication flows of a realm, through the admin API only. A flow is built from an alias: sub flows and
 * executions are added to a parent flow named by its alias, and read back as one flattened list per top level flow
 * ({@link #executions}).
 */
@ApplicationScoped
@RequiredArgsConstructor
public class KeycloakAuthFlows {
    private final Keycloak keycloak;

    public boolean exists(String realm, String alias) {
        return keycloak.realm(realm).flows().getFlows().stream().anyMatch(flow -> alias.equals(flow.getAlias()));
    }

    /** Copies the flow "from" under a new alias. */
    public void copy(String realm, String from, String newName) {
        keycloak.realm(realm).flows().copy(from, Map.of("newName", newName)).close();
    }

    /** Deletes the flow with this alias, nothing happens when there is none. A flow bound to the realm is refused by Keycloak. */
    public void delete(String realm, String alias) {
        AuthenticationManagementResource flows = keycloak.realm(realm).flows();
        flows.getFlows().stream()
                .filter(flow -> alias.equals(flow.getAlias()))
                .findFirst()
                .ifPresent(flow -> flows.deleteFlow(flow.getId()));
    }

    /** The whole tree of the top level flow, flattened in display order (each entry has its level). */
    public List<AuthenticationExecutionInfoRepresentation> executions(String realm, String topFlowAlias) {
        return keycloak.realm(realm).flows().getExecutions(topFlowAlias);
    }

    /** Removes an execution, or a sub flow with everything under it. */
    public void removeExecution(String realm, String executionId) {
        keycloak.realm(realm).flows().removeExecution(executionId);
    }

    /**
     * Adds a basic sub flow under the parent flow (alias) and @return the id of its execution, to set its requirement.
     *
     * @param topFlowAlias the top level flow: the new execution is found by reading its tree again
     */
    public String addSubFlow(String realm, String topFlowAlias, String parentAlias, String alias) {
        List<AuthenticationExecutionInfoRepresentation> before = executions(realm, topFlowAlias);
        keycloak.realm(realm).flows().addExecutionFlow(parentAlias,
                Map.of("alias", alias, "type", "basic-flow", "provider", "basic-flow"));
        return newExecutionId(realm, topFlowAlias, before);
    }

    /** Adds an execution of this authenticator provider under the parent flow (alias), @return its execution id. */
    public String addExecution(String realm, String topFlowAlias, String parentAlias, String providerId) {
        List<AuthenticationExecutionInfoRepresentation> before = executions(realm, topFlowAlias);
        keycloak.realm(realm).flows().addExecution(parentAlias, Map.of("provider", providerId));
        return newExecutionId(realm, topFlowAlias, before);
    }

    /** @param requirement REQUIRED, ALTERNATIVE, CONDITIONAL or DISABLED */
    public void setRequirement(String realm, String topFlowAlias, String parentAlias, String executionId,
                               String requirement) {
        AuthenticationManagementResource flows = keycloak.realm(realm).flows();
        AuthenticationExecutionInfoRepresentation execution = flows.getExecutions(topFlowAlias).stream()
                .filter(candidate -> executionId.equals(candidate.getId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No execution " + executionId + " in flow " + topFlowAlias));
        execution.setRequirement(requirement);
        flows.updateExecutions(parentAlias, execution);
    }

    /** Gives the execution a configuration with this alias. */
    public void addConfig(String realm, String executionId, String configAlias, Map<String, String> config) {
        AuthenticatorConfigRepresentation representation = new AuthenticatorConfigRepresentation();
        representation.setAlias(configAlias);
        representation.setConfig(config);
        keycloak.realm(realm).flows().newExecutionConfig(executionId, representation).close();
    }

    /** The configuration alias and values of an execution, when it has one. */
    public Optional<AuthenticatorConfigRepresentation> config(String realm, String configId) {
        return Optional.ofNullable(configId).map(id -> keycloak.realm(realm).flows().getAuthenticatorConfig(id));
    }

    private String newExecutionId(String realm, String topFlowAlias, List<AuthenticationExecutionInfoRepresentation> before) {
        Set<String> known = before.stream().map(AuthenticationExecutionInfoRepresentation::getId).collect(Collectors.toSet());
        return executions(realm, topFlowAlias).stream()
                .filter(execution -> !known.contains(execution.getId()))
                .findFirst()
                .map(AuthenticationExecutionInfoRepresentation::getId)
                .orElseThrow(() -> new IllegalStateException("The execution just added is not in flow " + topFlowAlias));
    }
}
