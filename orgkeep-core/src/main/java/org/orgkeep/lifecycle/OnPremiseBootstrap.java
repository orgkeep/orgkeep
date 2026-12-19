package org.orgkeep.lifecycle;

import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.model.CreateRealmRequest;
import org.orgkeep.api.model.DashboardClientSettings;
import org.orgkeep.api.model.LoginSecuritySettings;
import org.orgkeep.api.model.RealmManagementRoles;
import org.orgkeep.api.model.UpdateLoginClientRequest;
import org.orgkeep.api.model.SmtpSettings;
import org.orgkeep.components.realm.AdminClient;
import org.orgkeep.components.realm.BootstrapCredentials;
import org.orgkeep.components.realm.RealmBootstrap;
import org.orgkeep.components.realm.loginsecurity.ConfiguredLoginSecurity;
import org.orgkeep.config.OrgkeepConfig;
import org.orgkeep.repository.keycloak.KeycloakAdminAccess;
import org.orgkeep.repository.keycloak.KeycloakAdminAccess.Probe;
import org.orgkeep.repository.keycloak.KeycloakUnreachableException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Observes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

@Slf4j
@RequiredArgsConstructor
@Dependent
public class OnPremiseBootstrap {
    /** How long the first Keycloak probe is retried before giving up (decision 6 of #37, hardcoded, no property). */
    static final Duration STARTUP_RETRY_WINDOW = Duration.ofMinutes(2);
    private static final Duration INITIAL_BACKOFF = Duration.ofSeconds(1);
    private static final Duration MAX_BACKOFF = Duration.ofSeconds(10);
    private static final Duration WARN_INTERVAL = Duration.ofSeconds(20);

    private final OrgkeepConfig config;

    private final RealmProvisioner realmService;

    private final RealmBootstrap realmBootstrap;

    private final KeycloakAdminAccess adminAccess;

    private final BootstrapCredentialsSource bootstrapCredentials;

    private final ConfiguredLoginSecurity configuredLoginSecurity;

    private final RealmOwnerTwoFactorCheck realmOwnerTwoFactorCheck;

    // not @Inject: plain fields, overridden in tests so a startup retry does not really wait two minutes
    StartupClock clock = StartupClock.system();
    Sleeper sleeper = Sleeper.system();

    void onStart(@Observes StartupEvent ev) {
        if (config.mode() != OrgkeepConfig.Mode.ON_PREM) {
            log.info("Mode {}: no bootstrap", config.mode());
            return;
        }

        String realmName = required(config.realmName(), "orgkeep.realm-name", "ORGKEEP_REALM_NAME");
        String ownerEmail = required(config.owner().email(), "orgkeep.owner.email", "ORGKEEP_OWNER_EMAIL");
        String clientId = config.keycloak().clientId();
        String clientSecret = required(config.keycloak().clientSecret(), "orgkeep.keycloak.client-secret",
                "ORGKEEP_KEYCLOAK_CLIENT_SECRET");
        // checked before any call to Keycloak, like the settings above
        Optional<String> dashboardUrl = config.dashboard().url().map(OnPremiseBootstrap::checkedDashboardUrl);
        Optional<SmtpSettings> smtpSettings = smtpSettings(config.smtp());
        LoginSecuritySettings loginSecurity = configuredLoginSecurity.configured();
        Optional<BootstrapCredentials> bootstrap = bootstrapCredentials.read();

        try {
            // Orgkeep first asks for a token of its own admin client: master is never contacted on a normal boot.
            // Keycloak may still be starting (both start together in an orchestrator): retried for a while, see
            // probeWithStartupRetry. Only this first probe is retried: the rest of the sequence runs once Keycloak
            // has answered, and a later failure is not a "not started yet" case
            Probe probe = probeWithStartupRetry();
            if (probe == Probe.UNAUTHORIZED) {
                throw refusedClient(realmName, clientId);
            }
            boolean absent = probe == Probe.REALM_NOT_FOUND || !realmService.exists(realmName);

            if (absent) {
                BootstrapCredentials credentials = bootstrap.orElseThrow(() -> realmMissing(realmName, clientId));
                // only checked when the owner is created: Keycloak asks for them at login otherwise
                String ownerPassword = required(config.owner().password(), "orgkeep.owner.password", "ORGKEEP_OWNER_PASSWORD");
                checkOwnerPassword(ownerPassword, ownerEmail, config.owner().username().orElse(null));
                String firstName = required(config.owner().firstName(), "orgkeep.owner.first-name", "ORGKEEP_OWNER_FIRST_NAME");
                String lastName = required(config.owner().lastName(), "orgkeep.owner.last-name", "ORGKEEP_OWNER_LAST_NAME");
                CreateRealmRequest request = new CreateRealmRequest(realmName, ownerEmail, ownerPassword,
                        config.owner().username().orElse(null), config.owner().temporaryPassword(), firstName, lastName);
                realmBootstrap.createWithBootstrapAdmin(request, new AdminClient(clientId, clientSecret), credentials);
                if (probe != Probe.OK) {
                    // only a safety net: completeCreation already ran as the service account, so it worked.
                    // The admin client now points at a realm that exists
                    Probe second = adminAccess.probe();
                    if (second == Probe.UNAUTHORIZED) {
                        throw refusedClient(realmName, clientId);
                    }
                    if (second != Probe.OK) {
                        throw realmMissing(realmName, clientId);
                    }
                }
            } else {
                if (bootstrap.isPresent()) {
                    log.warn("Realm '{}' exists: KEYCLOAK_ADMIN_USER / KEYCLOAK_ADMIN_PASSWORD are not used, "
                            + "remove them from the environment", realmName);
                }
                // a realm created by an older version may lack what was added since
                realmService.ensureDefaults(realmName);
                log.info("Realm '{}' already exists, defaults checked", realmName);
                // the configuration names the realm owner, and only them
                realmService.enforceSingleOwner(realmName, config.owner().username(), ownerEmail);
                realmOwnerTwoFactorCheck.check(realmName, config.owner().username(), ownerEmail);
            }
            // at each startup: also repairs a realm created by an older version
            // (the service account narrows itself and realm-owner to RealmManagementRoles.GRANTED)
            realmService.enforceAdminRights(realmName, clientId);

            // the configuration wins at each startup, a change made in the Keycloak console is overwritten (on a
            // new realm nothing differs yet: no write, no WARN)
            realmService.configureLoginSecurity(realmName, loginSecurity);
            smtpSettings.ifPresent(settings -> realmService.configureSmtp(realmName, settings));
            dashboardUrl.ifPresentOrElse(
                    url -> realmService.ensureDashboardClient(realmName, new DashboardClientSettings(
                            config.dashboard().clientId(), url, config.dashboard().loginTheme().orElse(null))),
                    () -> config.dashboard().loginTheme().ifPresent(theme -> setDashboardLoginTheme(realmName, theme)));
        } catch (WebApplicationException e) {
            int status = e.getResponse().getStatus();
            if (status == Response.Status.FORBIDDEN.getStatusCode()) {
                throw new IllegalStateException(("The client '%s' of realm '%s' lacks rights on the admin API: its service "
                        + "account needs the roles of realm-management listed in the configuration reference (%s; or "
                        + "realm-admin, which Orgkeep narrows at the next startup), and the client must have Full scope "
                        + "allowed on (Clients > %s > Client scopes > Dedicated scope).")
                        .formatted(clientId, realmName, String.join(", ", RealmManagementRoles.GRANTED), clientId), e);
            }
            if (status == Response.Status.UNAUTHORIZED.getStatusCode()) {
                throw refusedClient(realmName, clientId);
            }
            throw e;
        }
    }

    /**
     * Retries {@code adminAccess.probe()} while it only reports Keycloak unreachable (connection failure, or a
     * 5xx: Keycloak starting, or a proxy in front of it not up yet), for about {@link #STARTUP_RETRY_WINDOW}.
     * Any other outcome (OK, REALM_NOT_FOUND, UNAUTHORIZED, or another exception) returns or throws immediately:
     * nothing else is retried.
     */
    private Probe probeWithStartupRetry() {
        Instant start = clock.now();
        Instant deadline = start.plus(STARTUP_RETRY_WINDOW);
        Duration backoff = INITIAL_BACKOFF;
        Instant nextWarnAt = null;
        int attempt = 0;
        while (true) {
            attempt++;
            try {
                return adminAccess.probe();
            } catch (KeycloakUnreachableException e) {
                Instant now = clock.now();
                Duration timeLeft = Duration.between(now, deadline);
                if (!timeLeft.isPositive()) {
                    throw new KeycloakUnreachableException(e.getMessage()
                            + " (gave up after retrying for %ds)".formatted(STARTUP_RETRY_WINDOW.toSeconds()), e);
                }
                if (attempt == 1) {
                    log.info("Keycloak not reachable yet at {}: retrying for up to {}s: {}",
                            adminAccess.serverUrl(), STARTUP_RETRY_WINDOW.toSeconds(), e.getMessage());
                } else if (nextWarnAt == null || !now.isBefore(nextWarnAt)) {
                    log.warn("Keycloak still not reachable at {}: retrying, {}s elapsed, {}s left before giving up",
                            adminAccess.serverUrl(), Duration.between(start, now).toSeconds(), timeLeft.toSeconds());
                    nextWarnAt = now.plus(WARN_INTERVAL);
                }
                // capped to timeLeft: the loop must not sleep past the deadline by up to MAX_BACKOFF
                sleep(backoff.compareTo(timeLeft) > 0 ? timeLeft : backoff);
                backoff = backoff.multipliedBy(2).compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : backoff.multipliedBy(2);
            }
        }
    }

    private void sleep(Duration duration) {
        try {
            sleeper.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for Keycloak to become reachable", e);
        }
    }

    private IllegalStateException realmMissing(String realmName, String clientId) {
        return new IllegalStateException(("Realm '%s' not found at %s. For the first startup, set KEYCLOAK_ADMIN_USER and "
                + "KEYCLOAK_ADMIN_PASSWORD (an admin of the master realm) so that Orgkeep creates the realm and its "
                + "client '%s'; remove them afterwards. Also check KEYCLOAK_URL and ORGKEEP_REALM_NAME.")
                .formatted(realmName, adminAccess.serverUrl(), clientId));
    }

    private static IllegalStateException refusedClient(String realmName, String clientId) {
        return new IllegalStateException(("Keycloak refused the client '%s' of realm '%s' (ORGKEEP_KEYCLOAK_CLIENT_ID / "
                + "ORGKEEP_KEYCLOAK_CLIENT_SECRET): wrong secret, or the client was deleted or disabled. Check "
                + "Clients > %s > Credentials in the Keycloak console of the realm; its events (failed CLIENT_LOGIN) "
                + "tell which one. A deleted client must be created again: confidential, service account enabled, "
                + "Full scope allowed on, service account with the roles of realm-management listed in the "
                + "configuration reference (%s; or realm-admin, which Orgkeep narrows at the next startup).")
                .formatted(clientId, realmName, clientId, String.join(", ", RealmManagementRoles.GRANTED)));
    }

    private void setDashboardLoginTheme(String realmName, String theme) {
        String clientId = config.dashboard().clientId();
        if (!realmService.setLoginTheme(realmName, clientId, theme)) {
            // no orgkeep.dashboard.url: Orgkeep does not create the client, the operator may create it later
            log.info("No client '{}' in realm '{}' yet: login theme '{}' set at the next startup", clientId, realmName, theme);
        }
    }

    /** The URL without its trailing slash, when it is an origin the dashboard client may redirect to. */
    private static String checkedDashboardUrl(String url) {
        String origin = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        if (!origin.matches(UpdateLoginClientRequest.ORIGIN)) {
            throw new IllegalStateException(("orgkeep.dashboard.url (ORGKEEP_DASHBOARD_URL) must be an origin: https://host[:port], "
                    + "or http://localhost[:port] for development, without path, user info or wildcard (got '%s')")
                    .formatted(url));
        }
        return origin;
    }

    /** Empty without a host (the realm keeps its settings); a host without a sender address is refused. */
    private static Optional<SmtpSettings> smtpSettings(OrgkeepConfig.Smtp smtp) {
        return smtp.host().filter(h -> !h.isBlank()).map(host -> {
            String from = smtp.from().filter(f -> !f.isBlank()).orElseThrow(() -> new IllegalStateException(
                    "orgkeep.smtp.from (ORGKEEP_SMTP_FROM) is required when orgkeep.smtp.host (ORGKEEP_SMTP_HOST) is set"));
            return new SmtpSettings(host, smtp.port(), from, smtp.fromDisplayName().orElse(null),
                    smtp.username().orElse(null), smtp.password().orElse(null), smtp.starttls(), smtp.ssl());
        });
    }

    /**
     * Refuses an owner password the effective password policy would refuse, before the realm is created: the same
     * rule as {@code RealmProvisionerImpl.checkOwnerPassword}, checked here too since this path never calls
     * {@code RealmProvisioner.create}. Not checked on an existing realm (the password is only used at creation).
     */
    private void checkOwnerPassword(String ownerPassword, String ownerEmail, String ownerUsername) {
        String username = ownerUsername != null ? ownerUsername : ownerEmail;
        if (configuredLoginSecurity.ownerPasswordRefused(ownerPassword, username, ownerEmail)) {
            throw new IllegalStateException(("orgkeep.owner.password (ORGKEEP_OWNER_PASSWORD) must have at least %d "
                    + "characters and differ from the owner's username and email: the password policy of the realm "
                    + "(orgkeep.login.password-min-length, ORGKEEP_LOGIN_PASSWORD_MIN_LENGTH) refuses it otherwise")
                    .formatted(configuredLoginSecurity.effectiveMinLength()));
        }
    }

    private static String required(Optional<String> value, String property, String envVar) {
        return value.filter(v -> !v.isBlank()).orElseThrow(() ->
                new IllegalStateException("%s (%s) is required in ON_PREM mode".formatted(property, envVar)));
    }
}
