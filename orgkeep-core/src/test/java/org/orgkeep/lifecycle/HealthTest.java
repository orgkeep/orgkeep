package org.orgkeep.lifecycle;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static io.restassured.RestAssured.given;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;

/**
 * Smoke test of quarkus-smallrye-health (#37): served on the main port in test (the management port is only used
 * in %prod, see application.properties). Anonymous by design: an orchestrator calls them without credentials.
 * <p>
 * Right after startup, the OIDC client of the default tenant may still be connecting (the realm is created a few
 * seconds into the startup sequence, by OnPremiseBootstrap, while Quarkus OIDC's own first connection attempt can
 * race ahead of it): the same transient "OIDC Server is not available" noted in realm-bootstrap.md. Nothing warms
 * the tenant up with a request here on purpose: {@link OidcTenantRetryCheck} is what is expected to retry it on its
 * own, so the readiness checks below (which only poll for a while to absorb its own retry interval) are the
 * regression test for that fix.
 */
@QuarkusTest
class HealthTest {
    @Test
    void livenessIsUpWithoutAnOidcCheck() {
        given().when().get("/q/health/live")
                .then().statusCode(200)
                .body("status", equalTo("UP"))
                .body("checks.name", not(hasItem(containsString("OIDC"))));
    }

    @Test
    void readinessIsUpAndIncludesTheOidcCheck() {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                given().when().get("/q/health/ready")
                        .then().statusCode(200)
                        .body("status", equalTo("UP"))
                        .body("checks.name", hasItem(containsString("OIDC"))));
    }

    @Test
    void startedIsUp() {
        given().when().get("/q/health/started")
                .then().statusCode(200)
                .body("status", equalTo("UP"));
    }

    @Test
    void aggregateHealthNeedsNoToken() {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                given().when().get("/q/health")
                        .then().statusCode(200)
                        .body("status", equalTo("UP")));
    }
}
