package org.orgkeep.lifecycle;

import io.quarkus.oidc.runtime.OidcUtils;
import io.quarkus.oidc.runtime.TenantConfigBean;
import io.quarkus.oidc.runtime.TenantConfigContext;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Unsticks Quarkus' own OIDC readiness check ({@code OidcTenantHealthCheck}), which never retries a tenant whose
 * client failed to initialize at startup on its own: only an actual incoming request through the OIDC auth
 * mechanism (one that hits a 401 challenge, or carries a bearer token) re-triggers that tenant's lazy init. On the
 * first startup (the realm does not exist yet) or when Keycloak starts after Orgkeep, nothing reaches that
 * mechanism before an orchestrator routes traffic to the pod, and nothing routes traffic before the pod is Ready:
 * without this check, {@code /q/health/ready} could stay DOWN forever (#37).
 * <p>
 * This check never decides readiness itself: it always reports UP, under its own name ({@link #CHECK_NAME}),
 * distinct from Quarkus' {@code OidcTenantHealthCheck}, which still makes the actual UP/DOWN call. This check only
 * retries the static tenants' initialization when <em>none</em> of them is ready yet, i.e. exactly the condition
 * under which that other check reports DOWN: retrying an always-unready tenant (e.g. the dashboard tenant on a
 * core-only deployment) on every single probe would otherwise be wasteful.
 * <p>
 * Relies on {@code io.quarkus.oidc.runtime} internals ({@link TenantConfigBean}, {@link OidcUtils}) that are not
 * public API and could change on a Quarkus upgrade. Accepted: Quarkus' own {@code OidcTenantHealthCheck} depends on
 * the same package, so a breaking change there would already need attention regardless of this check.
 * <p>
 * The decision of which tenants to retry ({@link #notReadyTenantsToRetry}) and the swallowing of a failed retry
 * ({@link #retrySafely}) are extracted as package-private static methods on plain inputs, not on
 * {@link TenantConfigContext} itself: that interface is sealed, which Mockito cannot mock, so {@code
 * OidcTenantRetryCheckTest} exercises these two methods directly instead.
 */
@Slf4j
@Readiness
@ApplicationScoped
@RequiredArgsConstructor
public class OidcTenantRetryCheck implements HealthCheck {
    static final String CHECK_NAME = "oidc-tenant-retry";
    private static final Duration INITIALIZE_TIMEOUT = Duration.ofSeconds(5);

    private final TenantConfigBean tenantConfigBean;

    @Override
    public HealthCheckResponse call() {
        Map<String, TenantConfigContext> tenants = allStaticTenants();
        Map<String, Boolean> readyByTenant = new LinkedHashMap<>();
        tenants.forEach((tenantId, tenant) -> readyByTenant.put(tenantId, tenant.ready()));

        List<String> retried = notReadyTenantsToRetry(readyByTenant);
        retried.forEach(tenantId -> retry(tenantId, tenants.get(tenantId)));
        return HealthCheckResponse.named(CHECK_NAME).up().withData("retried", retried.toString()).build();
    }

    /**
     * None when at least one tenant is already ready (exactly the condition under which Quarkus' own OIDC check
     * reports UP): retrying an always-unready tenant on every single probe would otherwise be wasteful. Otherwise,
     * every tenant that is not ready yet.
     */
    static List<String> notReadyTenantsToRetry(Map<String, Boolean> readyByTenant) {
        boolean anyReady = readyByTenant.values().stream().anyMatch(Boolean::booleanValue);
        if (anyReady) {
            return List.of();
        }
        return readyByTenant.entrySet().stream().filter(entry -> !entry.getValue()).map(Map.Entry::getKey).toList();
    }

    private void retry(String tenantId, TenantConfigContext tenant) {
        // same await pattern Quarkus' own startup path uses to initialize a static tenant
        retrySafely(tenantId, () -> tenant.initialize().await().atMost(INITIALIZE_TIMEOUT));
        if (tenant.ready()) {
            log.info("OIDC tenant '{}' became ready after a readiness probe retried it", tenantId);
        }
    }

    /**
     * Swallows any failure of the retry (including a timeout) so it never stops another tenant's retry nor
     * propagates to the health check itself: the tenant simply stays not ready until the next probe.
     */
    static void retrySafely(String tenantId, Runnable retryAction) {
        try {
            retryAction.run();
        } catch (Exception e) {
            log.debug("Retry of the OIDC tenant '{}' failed, will retry again at the next probe", tenantId, e);
        }
    }

    Map<String, TenantConfigContext> allStaticTenants() {
        Map<String, TenantConfigContext> tenants = new LinkedHashMap<>();
        tenants.put(OidcUtils.DEFAULT_TENANT_ID, tenantConfigBean.getDefaultTenant());
        tenants.putAll(tenantConfigBean.getStaticTenantsConfig());
        return tenants;
    }
}
