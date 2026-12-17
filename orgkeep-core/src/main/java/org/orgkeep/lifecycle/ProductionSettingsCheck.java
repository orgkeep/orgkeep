package org.orgkeep.lifecycle;

import org.orgkeep.config.OrgkeepConfig;
import io.quarkus.runtime.StartupEvent;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Observes;
import jakarta.interceptor.Interceptor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Warns at startup about settings the demo compose ships but a real deployment must not keep: demo data, Swagger UI
 * login, a weak password policy (#37). Only reads configuration, in every mode (ON_PREM or SAAS): non-breaking,
 * Orgkeep still starts.
 * <p>
 * "Looks like production" is guessed from {@code orgkeep.dashboard.url} being an {@code https} origin: the only
 * signal (decision 7 of #37). A core-only deployment (no dashboard URL) is never warned, whatever
 * {@code orgkeep.keycloak-public-url} is: that signal was rejected (not enough deployments to tell apart a
 * production core-only one from a dev one).
 */
@Slf4j
@RequiredArgsConstructor
@Dependent
public class ProductionSettingsCheck {
    static final int MIN_SAFE_PASSWORD_LENGTH = 8;

    private final OrgkeepConfig config;

    /** True when {@code orgkeep.dashboard.url} is an {@code https} origin: the one signal of a production deployment. */
    static boolean looksLikeProduction(OrgkeepConfig config) {
        return config.dashboard().url().filter(url -> url.toLowerCase().startsWith("https://")).isPresent();
    }

    // runs before OnPremiseBootstrap (whose observer keeps the default priority, APPLICATION + 500, see
    // DemoSeeder): the warnings show even when the bootstrap then fails or retries
    void onStart(@Observes @Priority(Interceptor.Priority.APPLICATION) StartupEvent ev) {
        if (!looksLikeProduction(config)) {
            return;
        }
        if (config.demo().enabled()) {
            log.warn("ORGKEEP_DEMO_ENABLED=true creates accounts with fixed passwords; never in production");
        }
        if (config.swaggerUi().login()) {
            log.warn("ORGKEEP_SWAGGER_UI_LOGIN=true lets a browser log in with a username and a password through "
                    + "Swagger UI; disable it in production");
        }
        config.login().passwordMinLength()
                .filter(length -> length < MIN_SAFE_PASSWORD_LENGTH)
                .ifPresent(length -> log.warn("ORGKEEP_LOGIN_PASSWORD_MIN_LENGTH={} is below {}; the default is 12",
                        length, MIN_SAFE_PASSWORD_LENGTH));
    }
}
