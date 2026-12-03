package org.orgkeep.dashboard.auth;

import io.vertx.ext.web.RoutingContext;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Plain unit test of init() and check(): a malformed ORGKEEP_DASHBOARD_URL must not crash startup with an unclear
 * error (#37 round 2). The existing startup validation (DashboardUrlCheck / OnPremiseBootstrap.checkedDashboardUrl)
 * is what reports the clear message on a genuinely invalid value in production; this filter only has to stay out of
 * the way.
 */
class LoginOriginCheckTest {
    private static LoginOriginCheck checkOf(String dashboardUrl) {
        LoginOriginCheck check = new LoginOriginCheck();
        check.dashboardUrl = dashboardUrl;
        check.init();
        return check;
    }

    @Test
    void parsesAWellFormedUrl() {
        LoginOriginCheck check = checkOf("https://dashboard.example.com");

        assertEquals("https://dashboard.example.com", check.configuredOrigin);
    }

    @Test
    void noSchemeLeavesTheOriginNull() {
        LoginOriginCheck check = checkOf("dashboard.example.com");

        assertNull(check.configuredOrigin);
    }

    @Test
    void aValueUriCreateRejectsLeavesTheOriginNull() {
        // a space is not a valid URI character: URI.create throws IllegalArgumentException
        LoginOriginCheck check = checkOf("https://dashboard example.com");

        assertNull(check.configuredOrigin);
    }

    @Test
    void initNeverThrowsOnAMalformedUrl() {
        assertDoesNotThrow(() -> checkOf("not a url"));
    }

    @Test
    void checkSkipsTheComparisonWithoutACrashWhenTheOriginIsNull() {
        LoginOriginCheck check = checkOf("not a url");
        AtomicBoolean calledNext = new AtomicBoolean();
        // a hand-rolled stub, not Mockito (not a dependency of this module): check() only calls next() on it,
        // since the null origin short-circuits before the path test
        RoutingContext rc = (RoutingContext) Proxy.newProxyInstance(
                RoutingContext.class.getClassLoader(), new Class<?>[] {RoutingContext.class},
                (InvocationHandler) (proxy, method, args) -> switch (method.getName()) {
                    case "normalizedPath" -> LoginOriginCheck.LOGIN_PATH;
                    case "next" -> {
                        calledNext.set(true);
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException(
                            "unexpected call to RoutingContext." + method.getName());
                });

        assertDoesNotThrow(() -> check.check(rc));
        assertTrue(calledNext.get());
    }
}
