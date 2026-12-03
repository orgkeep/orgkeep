package org.orgkeep.dashboard.auth;

import io.quarkus.vertx.http.runtime.filters.Filters;
import io.quarkus.vertx.http.runtime.security.SecurityHandlerPriorities;
import io.vertx.core.net.HostAndPort;
import io.vertx.ext.web.RoutingContext;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.net.URI;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Warns when a login request does not come from the configured {@code ORGKEEP_DASHBOARD_URL} (#37): behind a proxy
 * that is not forwarding the browser's scheme/host, or with a wrong variable, Keycloak otherwise only shows the
 * operator an opaque "Invalid parameter: redirect_uri". Non-blocking: the request goes on either way.
 * <p>
 * A Vert.x HTTP filter, not a JAX-RS filter: an anonymous call to {@code /api/auth/login} never reaches
 * {@link AuthResource}, since the "dashboard" tenant's proactive authentication answers with a redirect to Keycloak
 * before JAX-RS runs. This filter must therefore run <em>before</em> that challenge. Quarkus turns a filter's
 * priority into a Vert.x route order of {@code -priority} (see
 * {@code io.quarkus.vertx.http.runtime.VertxHttpRecorder#finalizeRouter}, which routes are evaluated by ascending
 * order): the higher the priority number, the earlier the filter runs. The authentication challenge itself is
 * installed at {@link SecurityHandlerPriorities#AUTHENTICATION} (200), so this filter needs a higher number.
 * Verified by {@code ForwardedHeadersTest}: an anonymous, mismatching request to {@code /api/auth/login} (which an
 * unauthenticated browser never gets past) still logs the WARN below.
 * <p>
 * Reads the request only through the {@link RoutingContext} given to the handler: no {@code @Context}, no
 * request-scoped bean injected into this {@code @ApplicationScoped} bean.
 */
@Slf4j
@ApplicationScoped
public class LoginOriginCheck {
    static final String LOGIN_PATH = "/api/auth/login";
    private static final long RATE_LIMIT_MILLIS = TimeUnit.MINUTES.toMillis(1);

    // no @Inject: Quarkus injects a field annotated @ConfigProperty on its own (see ServerInfoResource)
    @ConfigProperty(name = "orgkeep.dashboard.url")
    String dashboardUrl;

    // computed once in init(): the configuration never changes at runtime, no need to re-parse it on every request.
    // null when ORGKEEP_DASHBOARD_URL cannot be parsed as an origin: check() then skips the comparison entirely, and
    // the existing startup validation (DashboardUrlCheck / OnPremiseBootstrap.checkedDashboardUrl) is left to report
    // the clear error on a malformed value, instead of this filter crashing startup with a low-level one.
    String configuredOrigin;

    // epoch millis of the last WARN, 0 meaning none yet; attacker-controlled headers reach this filter on a port
    // not behind the proxy, hence the rate limit
    private final AtomicLong lastWarnAt = new AtomicLong();

    @PostConstruct
    void init() {
        try {
            URI uri = URI.create(dashboardUrl);
            if (uri.getScheme() == null || uri.getHost() == null) {
                return;
            }
            configuredOrigin = normalize(uri.getScheme(), uri.getHost(), uri.getPort());
        } catch (IllegalArgumentException e) {
            // malformed ORGKEEP_DASHBOARD_URL: leave configuredOrigin null, see its Javadoc
        }
    }

    void register(@Observes Filters filters) {
        // higher than SecurityHandlerPriorities.AUTHENTICATION (200): must run before the login challenge
        filters.register(this::check, SecurityHandlerPriorities.AUTHENTICATION + 1);
    }

    void check(RoutingContext rc) {
        if (configuredOrigin != null && LOGIN_PATH.equals(rc.normalizedPath())) {
            String resolvedOrigin = resolvedOrigin(rc);
            if (resolvedOrigin != null && !configuredOrigin.equals(resolvedOrigin)) {
                warn(resolvedOrigin);
            }
        }
        rc.next();
    }

    private String resolvedOrigin(RoutingContext rc) {
        HostAndPort authority = rc.request().authority();
        if (authority == null || authority.host() == null) {
            // no Host header to compare against: nothing to warn about
            return null;
        }
        return normalize(rc.request().scheme(), authority.host(), authority.port());
    }

    private void warn(String resolvedOrigin) {
        long now = System.currentTimeMillis();
        long last = lastWarnAt.get();
        if (now - last < RATE_LIMIT_MILLIS || !lastWarnAt.compareAndSet(last, now)) {
            return;
        }
        log.warn("Dashboard login reached as {} but ORGKEEP_DASHBOARD_URL is {}: Keycloak will refuse the "
                        + "redirect_uri. Behind a reverse proxy, make it send X-Forwarded-Proto, X-Forwarded-Host "
                        + "and X-Forwarded-Port; otherwise fix ORGKEEP_DASHBOARD_URL.",
                resolvedOrigin, configuredOrigin);
    }

    /**
     * scheme://host, with the port only when it is not the default one of the scheme. Lowercased: a differently
     * cased X-Forwarded-Host (or scheme) must not look like a mismatch.
     */
    private static String normalize(String scheme, String host, int port) {
        String lowerScheme = scheme.toLowerCase();
        int effectivePort = port <= 0 ? defaultPort(lowerScheme) : port;
        String portSuffix = effectivePort == defaultPort(lowerScheme) ? "" : ":" + effectivePort;
        return lowerScheme + "://" + host.toLowerCase() + portSuffix;
    }

    private static int defaultPort(String scheme) {
        return "https".equals(scheme) ? 443 : 80;
    }
}
