package org.orgkeep.lifecycle;

import io.quarkus.oidc.runtime.OidcUtils;
import io.quarkus.oidc.runtime.TenantConfigBean;
import io.quarkus.oidc.runtime.TenantConfigContext;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Plain unit test, no @QuarkusTest: {@link TenantConfigContext} is a sealed interface Mockito cannot mock, so
 * OidcTenantRetryCheck's decision logic is tested here directly on plain inputs (see its class Javadoc), instead of
 * relying on the HealthTest readiness assertion (which only polls the real health endpoint and cannot force the
 * not-ready branch on demand, see its own Javadoc).
 * <p>
 * {@link TenantConfigBean} itself is a final class but a regular one (not sealed): Mockito mocks it to test
 * allStaticTenants() without starting Keycloak. Its tenant values are left null on purpose: that method never
 * calls anything on them, only combines the default tenant with the static ones by id.
 */
class OidcTenantRetryCheckTest {
    @Test
    void noTenantIsRetriedWhenAtLeastOneIsReady() {
        Map<String, Boolean> readyByTenant = new LinkedHashMap<>();
        readyByTenant.put("Default", true);
        readyByTenant.put("dashboard", false);

        assertTrue(OidcTenantRetryCheck.notReadyTenantsToRetry(readyByTenant).isEmpty());
    }

    @Test
    void everyNotReadyTenantIsRetriedWhenNoneIsReady() {
        Map<String, Boolean> readyByTenant = new LinkedHashMap<>();
        readyByTenant.put("Default", false);
        readyByTenant.put("dashboard", false);

        assertEquals(readyByTenant.keySet(), Set.copyOf(OidcTenantRetryCheck.notReadyTenantsToRetry(readyByTenant)));
    }

    @Test
    void aFailedRetryIsSwallowed() {
        assertDoesNotThrow(() -> OidcTenantRetryCheck.retrySafely("Default", () -> {
            throw new RuntimeException("boom");
        }));
    }

    @Test
    void aSuccessfulRetryRunsTheAction() {
        AtomicBoolean ran = new AtomicBoolean();

        OidcTenantRetryCheck.retrySafely("Default", () -> ran.set(true));

        assertTrue(ran.get());
    }

    @Test
    void allStaticTenantsIncludesTheDefaultTenantAlongsideTheStaticOnes() {
        TenantConfigBean bean = mock(TenantConfigBean.class);
        when(bean.getDefaultTenant()).thenReturn(null);
        Map<String, TenantConfigContext> staticTenants = new LinkedHashMap<>();
        staticTenants.put("dashboard", null);
        when(bean.getStaticTenantsConfig()).thenReturn(staticTenants);
        OidcTenantRetryCheck check = new OidcTenantRetryCheck(bean);

        Map<String, TenantConfigContext> tenants = check.allStaticTenants();

        assertTrue(tenants.containsKey(OidcUtils.DEFAULT_TENANT_ID), tenants.toString());
        assertTrue(tenants.containsKey("dashboard"), tenants.toString());
    }
}
