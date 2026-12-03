package org.orgkeep.dashboard.auth;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Behind a reverse proxy (#37): quarkus.http.proxy.* is %prod only (see application.properties), so a dedicated
 * profile turns it on here. One restart for the whole class covers the login redirect_uri, the login-origin WARN
 * (LoginOriginCheck) and the forbidden-case regression, instead of one @QuarkusTest per concern.
 * <p>
 * Ordered: LoginOriginCheck's rate limit (one WARN per minute) is a single counter for the whole application, shared
 * by every test method here. Running the mismatch check first, right after startup, is what makes it observe an
 * actual WARN; the later tests only assert on the <em>change</em> in the WARN count, which holds whatever the
 * limiter's state already is.
 */
@QuarkusTest
@TestProfile(ForwardedHeadersTest.ForwardedHeaders.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ForwardedHeadersTest {
    public static class ForwardedHeaders implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "quarkus.http.proxy.proxy-address-forwarding", "true",
                    "quarkus.http.proxy.allow-x-forwarded", "true",
                    "quarkus.http.proxy.enable-forwarded-host", "true");
        }
    }

    private static final String LOGIN = "/api/auth/login";
    // %test.orgkeep.dashboard.url, unchanged by this profile: http://localhost:<test port>
    private static final String FORGED_PROTO = "https";
    private static final String FORGED_HOST = "dashboard.example.test";

    private final List<LogRecord> records = new CopyOnWriteArrayList<>();
    private final Logger logger = Logger.getLogger(LoginOriginCheck.class.getName());
    private final Handler handler = new Handler() {
        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

    @BeforeEach
    void setUp() {
        logger.addHandler(handler);
    }

    @AfterEach
    void tearDown() {
        logger.removeHandler(handler);
    }

    // ---- the login-origin WARN (decision 2, LoginOriginCheck): see the class comment for the ordering ----

    @Test
    @Order(1)
    void warnsWhenTheOriginDoesNotMatchTheDashboardUrl() {
        given().redirects().follow(false)
                .header("X-Forwarded-Proto", FORGED_PROTO)
                .header("X-Forwarded-Host", FORGED_HOST)
                .when().get(LOGIN);

        assertEquals(1, records.size());
        String message = records.getFirst().getMessage();
        assertTrue(message.contains(FORGED_PROTO + "://" + FORGED_HOST), message);
        assertTrue(message.contains("ORGKEEP_DASHBOARD_URL"), message);
    }

    @Test
    @Order(2)
    void warnsAtMostOncePerMinute() {
        given().redirects().follow(false)
                .header("X-Forwarded-Proto", FORGED_PROTO)
                .header("X-Forwarded-Host", FORGED_HOST)
                .when().get(LOGIN);
        int afterFirstRequest = records.size();

        given().redirects().follow(false)
                .header("X-Forwarded-Proto", FORGED_PROTO)
                .header("X-Forwarded-Host", FORGED_HOST)
                .when().get(LOGIN);

        // no new WARN on this request right behind the previous one (here, or in the test above)
        assertEquals(afterFirstRequest, records.size());
    }

    @Test
    @Order(3)
    void noWarnWhenTheOriginMatches() {
        int before = records.size();

        given().redirects().follow(false).when().get(LOGIN);

        assertEquals(before, records.size());
    }

    // ---- redirect_uri and the Secure flag of the state cookie (decision 1) ----

    @Test
    @Order(4)
    void redirectUriFollowsTheForwardedHeaders() {
        String expectedRedirectUri = URLEncoder.encode(FORGED_PROTO + "://" + FORGED_HOST + LOGIN,
                StandardCharsets.UTF_8);

        given().redirects().follow(false)
                .header("X-Forwarded-Proto", FORGED_PROTO)
                .header("X-Forwarded-Host", FORGED_HOST)
                .when().get(LOGIN)
                .then().statusCode(302)
                .header("Location", containsString("redirect_uri=" + expectedRedirectUri));
    }

    @Test
    @Order(5)
    void theStateCookieIsSecureBehindTheProxy() {
        List<String> setCookies = given().redirects().follow(false)
                .header("X-Forwarded-Proto", FORGED_PROTO)
                .header("X-Forwarded-Host", FORGED_HOST)
                .when().get(LOGIN)
                .then().statusCode(302)
                .extract().headers().getValues("Set-Cookie");

        String stateCookie = setCookies.stream().filter(cookie -> cookie.startsWith("q_auth"))
                .findFirst().orElseThrow(() -> new AssertionError("No q_auth cookie in " + setCookies));
        assertTrue(stateCookie.contains("Secure"), stateCookie);
    }

    // ---- regression: a forged X-Forwarded-Host must not change authorization (Security section of #37) ----

    @Test
    @Order(6)
    @TestSecurity(user = "alice")
    void realmOwnerEndpointStillRefusedWithoutTheRole() {
        given().header("X-Forwarded-Host", FORGED_HOST)
                .when().get("/api/admin/catalogs")
                .then().statusCode(403);
    }

    @Test
    @Order(7)
    @TestSecurity(user = "olga", roles = "org-acme:org-admin")
    void orgEndpointOfAnotherOrgStillRefused() {
        given().header("X-Forwarded-Host", FORGED_HOST)
                .when().get("/api/organisations/{org}/members", "another-org")
                .then().statusCode(403);
    }
}
