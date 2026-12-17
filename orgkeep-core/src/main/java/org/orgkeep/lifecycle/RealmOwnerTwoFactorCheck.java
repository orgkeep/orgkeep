package org.orgkeep.lifecycle;

import java.util.Optional;

import jakarta.enterprise.context.Dependent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.UserRepresentation;
import org.orgkeep.api.model.TwoFactor;
import org.orgkeep.config.OrgkeepConfig;
import org.orgkeep.repository.keycloak.KeycloakUsers;

/**
 * Warns at startup (ON_PREM) when a production-looking deployment has a realm owner without a second factor (#124).
 * Not required by default: it would get in the way of anyone trying Orgkeep, and a realm owner in production turns
 * it on anyway. Kept apart from {@link ProductionSettingsCheck}, which only reads configuration: this one reads the
 * user in Keycloak. Never blocks the startup: a failure is logged and ignored.
 */
@Slf4j
@RequiredArgsConstructor
@Dependent
public class RealmOwnerTwoFactorCheck {
    /** Keycloak's required action that makes the user enrol an authenticator at the next login. */
    static final String CONFIGURE_TOTP = "CONFIGURE_TOTP";

    private final OrgkeepConfig config;

    private final KeycloakUsers users;

    /** Called once the realm owner of the configuration is known to exist (see OnPremiseBootstrap). */
    void check(String realmName, Optional<String> username, String email) {
        if (!ProductionSettingsCheck.looksLikeProduction(config) || config.demo().enabled()) {
            return;
        }
        try {
            Optional<UserRepresentation> found = username
                    .map(u -> users.findByUsername(realmName, u))
                    .orElseGet(() -> users.findIdByEmail(realmName, email).flatMap(id -> users.find(realmName, id)));
            if (found.isEmpty()) {
                return;
            }
            UserRepresentation owner = found.get();
            // an enrolment already asked for counts as done: the warning would otherwise show until the next login
            boolean enrolmentPending = owner.getRequiredActions() != null
                    && owner.getRequiredActions().contains(CONFIGURE_TOTP);
            if (enrolmentPending) {
                return;
            }
            boolean hasOtp = users.credentials(realmName, owner.getId()).stream()
                    .anyMatch(credential -> TwoFactor.OTP_CREDENTIAL.equals(credential.getType()));
            if (!hasOtp) {
                log.warn("Realm owner '{}' of realm '{}' has no two-factor authentication; turn it on in production "
                        + "(Keycloak console: required action \"Configure OTP\" on the user)",
                        owner.getUsername(), realmName);
            }
        } catch (RuntimeException e) {
            log.warn("Could not check the two-factor authentication of the realm owner of realm '{}': {}",
                    realmName, e.getMessage());
        }
    }
}
