package org.orgkeep.dashboard;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Health in the dashboard (#37): served on the main port in test, like the core (see application.properties). The
 * dashboard has two OIDC tenants (see auth/DashboardTenantResolver), so readiness must show both.
 * <p>
 * Right after startup each tenant's OIDC client may still be connecting. Nothing warms either tenant up with a
 * request here on purpose: {@code org.orgkeep.lifecycle.OidcTenantRetryCheck} (core) is what is expected to retry
 * them on its own, so the readiness check below (which only polls for a while to absorb its own retry interval) is
 * the regression test for that fix.
 */
@QuarkusTest
class HealthTest {
    // Quarkus reports a single check named "OIDC Provider Health Check", with one data entry per tenant (keyed by
    // the tenant id, since neither tenant sets client-name): "Default" and "dashboard" here.
    @Test
    void readinessIncludesBothOidcTenants() {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            Map<String, Object> data = given().when().get("/q/health/ready")
                    .then().statusCode(200)
                    .extract().jsonPath().getMap("checks.find { it.name == 'OIDC Provider Health Check' }.data");
            assertTrue(data.containsKey("Default"), data.toString());
            assertTrue(data.containsKey("dashboard"), data.toString());
        });
    }
}
