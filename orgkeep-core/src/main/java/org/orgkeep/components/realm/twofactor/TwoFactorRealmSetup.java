package org.orgkeep.components.realm.twofactor;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.AuthenticationExecutionInfoRepresentation;
import org.orgkeep.api.exceptions.TwoFactorNotSetUpException;
import org.orgkeep.api.model.TwoFactor;
import org.orgkeep.repository.keycloak.KeycloakAuthFlows;
import org.orgkeep.repository.keycloak.KeycloakRealms;

import java.util.List;
import java.util.Map;

/**
 * What a realm needs for an organisation to require a second factor: the roles otp-required and otp-enforced, and
 * a copy of the browser flow that reads them, bound as the realm's browser flow. Built with the admin API only, at
 * realm creation only (a realm created before is never caught up, no migration in 0.x): {@link #check} tells a
 * realm without it, and turning a policy on there fails loudly.
 * <p>
 * The flow is a copy of "browser" where the default conditional 2FA sub flow is replaced by two conditional sub flows
 * that never both fire: A asks the OTP form of a user holding otp-required (a user without OTP is sent to the
 * enrolment page by the form itself), B asks it of a user who has one and does not hold the role (voluntary OTP).
 */
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class TwoFactorRealmSetup {
    private static final String OTP_FORM = "auth-otp-form";
    private static final String CONDITION_ROLE = "conditional-user-role";
    private static final String CONDITION_CONFIGURED = "conditional-user-configured";
    private static final String REQUIRED = "REQUIRED";
    private static final String CONDITIONAL = "CONDITIONAL";

    private final KeycloakRealms realms;
    private final KeycloakAuthFlows flows;

    /**
     * Creates the roles, builds the flow and binds it, in that order: the binding is last, so a realm bound to the
     * flow is a complete one. Resumable: an unbound flow left by a failed call is deleted and rebuilt, a bound one
     * means the job is done.
     */
    public void setup(String realm) {
        realms.createRealmRoleIfAbsent(realm, TwoFactor.REQUIRED_ROLE,
                "Members of the organisation must use a second factor");
        realms.createRealmRoleIfAbsent(realm, TwoFactor.ENFORCED_ROLE,
                "Members of the organisation must use a second factor, imposed by the realm owner");
        realms.addRealmRoleToComposite(realm, TwoFactor.ENFORCED_ROLE, TwoFactor.REQUIRED_ROLE);

        if (TwoFactor.FLOW_ALIAS.equals(realms.browserFlow(realm))) {
            return;
        }
        if (flows.exists(realm, TwoFactor.FLOW_ALIAS)) {
            log.warn("Realm '{}' has an unbound flow '{}' left by an earlier attempt: rebuilt", realm, TwoFactor.FLOW_ALIAS);
            flows.delete(realm, TwoFactor.FLOW_ALIAS);
        }
        buildFlow(realm);
        realms.setBrowserFlow(realm, TwoFactor.FLOW_ALIAS);
        log.info("Two-factor setup done in realm '{}'", realm);
    }

    /**
     * @throws TwoFactorNotSetUpException if a role is missing or the realm's browser flow is not ours; logged at ERROR
     */
    public void check(String realm) {
        for (String role : List.of(TwoFactor.REQUIRED_ROLE, TwoFactor.ENFORCED_ROLE)) {
            if (!realms.realmRoleExists(realm, role)) {
                throw notSetUp(realm, "role " + role + " is missing");
            }
        }
        String bound = realms.browserFlow(realm);
        if (!TwoFactor.FLOW_ALIAS.equals(bound)) {
            throw notSetUp(realm, "the browser flow is '" + bound + "', not '" + TwoFactor.FLOW_ALIAS + "'");
        }
    }

    private TwoFactorNotSetUpException notSetUp(String realm, String cause) {
        log.error("Realm '{}' has no two-factor setup: {}. It was created before two-factor support, or its browser "
                + "flow was changed in the console", realm, cause);
        return new TwoFactorNotSetUpException(cause);
    }

    private void buildFlow(String realm) {
        String top = TwoFactor.FLOW_ALIAS;
        flows.copy(realm, "browser", top);
        String forms = removeDefaultSecondFactor(realm, top);

        String requiredFlow = top + " required";
        String subFlowA = flows.addSubFlow(realm, top, forms, requiredFlow);
        flows.setRequirement(realm, top, forms, subFlowA, CONDITIONAL);
        String hasRole = flows.addExecution(realm, top, requiredFlow, CONDITION_ROLE);
        flows.setRequirement(realm, top, requiredFlow, hasRole, REQUIRED);
        flows.addConfig(realm, hasRole, "otp-required-role",
                Map.of("condUserRole", TwoFactor.REQUIRED_ROLE, "negate", "false"));
        String otpA = flows.addExecution(realm, top, requiredFlow, OTP_FORM);
        flows.setRequirement(realm, top, requiredFlow, otpA, REQUIRED);

        String voluntaryFlow = top + " voluntary";
        String subFlowB = flows.addSubFlow(realm, top, forms, voluntaryFlow);
        flows.setRequirement(realm, top, forms, subFlowB, CONDITIONAL);
        String configured = flows.addExecution(realm, top, voluntaryFlow, CONDITION_CONFIGURED);
        flows.setRequirement(realm, top, voluntaryFlow, configured, REQUIRED);
        String hasNoRole = flows.addExecution(realm, top, voluntaryFlow, CONDITION_ROLE);
        flows.setRequirement(realm, top, voluntaryFlow, hasNoRole, REQUIRED);
        flows.addConfig(realm, hasNoRole, "otp-voluntary-role",
                Map.of("condUserRole", TwoFactor.REQUIRED_ROLE, "negate", "true"));
        String otpB = flows.addExecution(realm, top, voluntaryFlow, OTP_FORM);
        flows.setRequirement(realm, top, voluntaryFlow, otpB, REQUIRED);
    }

    /**
     * Deletes the sub flow of the copy that holds the OTP form (Keycloak's own conditional 2FA: it never forces a
     * user without a second factor to set one up). Found by content, not by display name, which Keycloak may
     * rename between versions. @return the alias of the flow it was in (the "forms" sub flow), where A and B go
     */
    private String removeDefaultSecondFactor(String realm, String top) {
        List<AuthenticationExecutionInfoRepresentation> executions = flows.executions(realm, top);
        for (int i = 0; i < executions.size(); i++) {
            AuthenticationExecutionInfoRepresentation otp = executions.get(i);
            if (!OTP_FORM.equals(otp.getProviderId())) {
                continue;
            }
            // the sub flow holding it: the nearest flow before it, one level up
            for (int j = i - 1; j >= 0; j--) {
                AuthenticationExecutionInfoRepresentation candidate = executions.get(j);
                if (Boolean.TRUE.equals(candidate.getAuthenticationFlow()) && candidate.getLevel() == otp.getLevel() - 1) {
                    String parent = parentFlowAlias(executions, j);
                    flows.removeExecution(realm, candidate.getId());
                    return parent;
                }
            }
        }
        throw new IllegalStateException("The browser flow of realm '%s' has no OTP form to replace".formatted(realm));
    }

    private static String parentFlowAlias(List<AuthenticationExecutionInfoRepresentation> executions, int index) {
        int level = executions.get(index).getLevel();
        for (int j = index - 1; j >= 0; j--) {
            AuthenticationExecutionInfoRepresentation candidate = executions.get(j);
            if (Boolean.TRUE.equals(candidate.getAuthenticationFlow()) && candidate.getLevel() == level - 1) {
                return candidate.getDisplayName();
            }
        }
        throw new IllegalStateException("The sub flow holding the OTP form has no parent flow");
    }
}
