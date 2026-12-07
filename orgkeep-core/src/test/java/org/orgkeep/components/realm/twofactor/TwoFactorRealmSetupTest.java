package org.orgkeep.components.realm.twofactor;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.representations.idm.AuthenticationExecutionInfoRepresentation;
import org.orgkeep.api.exceptions.TwoFactorNotSetUpException;
import org.orgkeep.api.model.TwoFactor;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.repository.keycloak.KeycloakAuthFlows;
import org.orgkeep.repository.keycloak.KeycloakRealms;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The two-factor setup of a realm, built by the admin API: the two roles, the copy of the browser flow with its two
 * conditional sub flows, and the binding. A throwaway realm per test: each one builds (or breaks) the setup.
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TwoFactorRealmSetupTest {
    @Inject TwoFactorRealmSetup setup;
    @Inject KeycloakAuthFlows flows;
    @Inject KeycloakRealms realms;

    private TestRealm testRealm;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
        setup.setup(testRealm.name());
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    @Test
    void createsTheTwoRolesWithEnforcedCompositeOfRequired() {
        String realm = testRealm.name();
        assertTrue(realms.realmRoleExists(realm, TwoFactor.REQUIRED_ROLE));
        assertTrue(realms.realmRoleExists(realm, TwoFactor.ENFORCED_ROLE));
        assertEquals(List.of(TwoFactor.REQUIRED_ROLE), realms.realmRoleComposites(realm, TwoFactor.ENFORCED_ROLE));
        assertEquals(List.of(), realms.realmRoleComposites(realm, TwoFactor.REQUIRED_ROLE));
    }

    @Test
    void bindsTheFlowAndBuildsTheTwoConditionalSubFlows() {
        String realm = testRealm.name();
        assertEquals(TwoFactor.FLOW_ALIAS, realms.browserFlow(realm));
        assertNull(realms.attribute(realm, TwoFactor.ALL_ORGS_ATTRIBUTE).orElse(null));

        List<AuthenticationExecutionInfoRepresentation> executions = flows.executions(realm, TwoFactor.FLOW_ALIAS);
        // Keycloak's own conditional 2FA sub flow is gone: only our two OTP forms are left
        assertEquals(2, executions.stream().filter(e -> "auth-otp-form".equals(e.getProviderId())).count());
        assertFalse(executions.stream().anyMatch(e -> e.getDisplayName() != null
                && e.getDisplayName().endsWith("Browser - Conditional 2FA")));
        assertFalse(executions.stream().anyMatch(e -> "webauthn-authenticator".equals(e.getProviderId())));
        // the organisation part and the username / password form stay as they are
        assertTrue(executions.stream().anyMatch(e -> "auth-username-password-form".equals(e.getProviderId())));
        assertTrue(executions.stream().anyMatch(e -> "organization".equals(e.getProviderId())
                || (e.getDisplayName() != null && e.getDisplayName().contains("Organization"))));

        AuthenticationExecutionInfoRepresentation required = subFlow(executions, TwoFactor.FLOW_ALIAS + " required");
        AuthenticationExecutionInfoRepresentation voluntary = subFlow(executions, TwoFactor.FLOW_ALIAS + " voluntary");
        assertEquals("CONDITIONAL", required.getRequirement());
        assertEquals("CONDITIONAL", voluntary.getRequirement());
        assertEquals(List.of("conditional-user-role", "auth-otp-form"), childrenProviders(executions, required));
        assertEquals(List.of("conditional-user-configured", "conditional-user-role", "auth-otp-form"),
                childrenProviders(executions, voluntary));
        assertTrue(childrenOf(executions, required).stream().allMatch(e -> "REQUIRED".equals(e.getRequirement())));
        assertTrue(childrenOf(executions, voluntary).stream().allMatch(e -> "REQUIRED".equals(e.getRequirement())));

        assertEquals(Map.of("condUserRole", TwoFactor.REQUIRED_ROLE, "negate", "false"),
                config(realm, childrenOf(executions, required).get(0)));
        assertEquals(Map.of("condUserRole", TwoFactor.REQUIRED_ROLE, "negate", "true"),
                config(realm, childrenOf(executions, voluntary).get(1)));
    }

    @Test
    void aSecondCallChangesNothing() {
        String realm = testRealm.name();
        List<String> before = flows.executions(realm, TwoFactor.FLOW_ALIAS).stream()
                .map(AuthenticationExecutionInfoRepresentation::getId).toList();
        setup.setup(realm);
        List<String> after = flows.executions(realm, TwoFactor.FLOW_ALIAS).stream()
                .map(AuthenticationExecutionInfoRepresentation::getId).toList();
        assertEquals(before, after);
    }

    @Test
    void anUnboundHalfBuiltFlowIsRebuilt() {
        TestRealm realm = TestRealm.create();
        try {
            // a previous call that failed after the copy: the flow exists, empty of our sub flows, and is not bound
            flows.copy(realm.name(), "browser", TwoFactor.FLOW_ALIAS);
            assertTrue(flows.exists(realm.name(), TwoFactor.FLOW_ALIAS));
            assertEquals("browser", realms.browserFlow(realm.name()));

            setup.setup(realm.name());

            assertEquals(TwoFactor.FLOW_ALIAS, realms.browserFlow(realm.name()));
            assertEquals(2, flows.executions(realm.name(), TwoFactor.FLOW_ALIAS).stream()
                    .filter(e -> "auth-otp-form".equals(e.getProviderId())).count());
            assertDoesNotThrow(() -> setup.check(realm.name()));
        } finally {
            realm.close();
        }
    }

    @Test
    void checkRefusesARealmWithoutSetup() {
        TestRealm bare = TestRealm.create();
        try {
            TwoFactorNotSetUpException e = assertThrows(TwoFactorNotSetUpException.class, () -> setup.check(bare.name()));
            assertTrue(e.getMessage().contains("no two-factor setup"));
            // roles but another browser flow bound (rebound in the console)
            setup.setup(bare.name());
            realms.setBrowserFlow(bare.name(), "browser");
            assertThrows(TwoFactorNotSetUpException.class, () -> setup.check(bare.name()));
        } finally {
            bare.close();
        }
    }

    private static AuthenticationExecutionInfoRepresentation subFlow(List<AuthenticationExecutionInfoRepresentation> executions, String alias) {
        return executions.stream().filter(e -> alias.equals(e.getDisplayName())).findFirst().orElseThrow();
    }

    private static List<AuthenticationExecutionInfoRepresentation> childrenOf(List<AuthenticationExecutionInfoRepresentation> executions,
                                                                             AuthenticationExecutionInfoRepresentation flow) {
        int start = executions.indexOf(flow) + 1;
        int level = flow.getLevel() + 1;
        return executions.subList(start, executions.size()).stream()
                .takeWhile(e -> e.getLevel() >= level)
                .filter(e -> e.getLevel() == level)
                .toList();
    }

    private static List<String> childrenProviders(List<AuthenticationExecutionInfoRepresentation> executions,
                                                  AuthenticationExecutionInfoRepresentation flow) {
        return childrenOf(executions, flow).stream().map(AuthenticationExecutionInfoRepresentation::getProviderId).toList();
    }

    private Map<String, String> config(String realm, AuthenticationExecutionInfoRepresentation execution) {
        return flows.config(realm, execution.getAuthenticationConfig()).orElseThrow().getConfig();
    }
}
