package org.orgkeep.lifecycle;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.orgkeep.config.OrgkeepConfig;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Plain JUnit (no Quarkus): only the logged WARNs matter, captured through a java.util.logging Handler (the slf4j
 * logger of the class is bridged to JBoss LogManager even outside Quarkus, see the surefire configuration).
 */
class ProductionSettingsCheckTest {
    private final OrgkeepConfig config = mock(OrgkeepConfig.class);
    private final OrgkeepConfig.Dashboard dashboard = mock(OrgkeepConfig.Dashboard.class);
    private final OrgkeepConfig.Demo demo = mock(OrgkeepConfig.Demo.class);
    private final OrgkeepConfig.SwaggerUi swaggerUi = mock(OrgkeepConfig.SwaggerUi.class);
    private final OrgkeepConfig.Login login = mock(OrgkeepConfig.Login.class);
    private final ProductionSettingsCheck check = new ProductionSettingsCheck();

    private final List<LogRecord> records = new CopyOnWriteArrayList<>();
    private final Logger logger = Logger.getLogger(ProductionSettingsCheck.class.getName());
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
        when(config.dashboard()).thenReturn(dashboard);
        when(config.demo()).thenReturn(demo);
        when(config.swaggerUi()).thenReturn(swaggerUi);
        when(config.login()).thenReturn(login);
        when(demo.enabled()).thenReturn(false);
        when(swaggerUi.login()).thenReturn(false);
        when(login.passwordMinLength()).thenReturn(Optional.empty());
        check.config = config;

        logger.addHandler(handler);
        logger.setLevel(Level.ALL);
    }

    @AfterEach
    void tearDown() {
        logger.removeHandler(handler);
    }

    @Test
    void httpsWithDemoEnabledWarnsAboutIt() {
        productionDashboardUrl();
        when(demo.enabled()).thenReturn(true);

        check.onStart(null);

        assertEquals(1, warnings().size());
        assertTrue(warnings().get(0).contains("ORGKEEP_DEMO_ENABLED"), warnings().get(0));
    }

    @Test
    void httpsWithSwaggerUiLoginWarnsAboutIt() {
        productionDashboardUrl();
        when(swaggerUi.login()).thenReturn(true);

        check.onStart(null);

        assertEquals(1, warnings().size());
        assertTrue(warnings().get(0).contains("ORGKEEP_SWAGGER_UI_LOGIN"), warnings().get(0));
    }

    @Test
    void httpsWithPasswordMinLengthZeroWarnsAboutIt() {
        productionDashboardUrl();
        when(login.passwordMinLength()).thenReturn(Optional.of(0));

        check.onStart(null);

        assertEquals(1, warnings().size());
        assertTrue(warnings().get(0).contains("ORGKEEP_LOGIN_PASSWORD_MIN_LENGTH"), warnings().get(0));
    }

    @Test
    void httpsWithPasswordMinLengthSevenWarnsAboutIt() {
        productionDashboardUrl();
        when(login.passwordMinLength()).thenReturn(Optional.of(7));

        check.onStart(null);

        assertEquals(1, warnings().size());
        assertTrue(warnings().get(0).contains("ORGKEEP_LOGIN_PASSWORD_MIN_LENGTH"), warnings().get(0));
    }

    @Test
    void httpsWithPasswordMinLengthEightOrTwelveWarnsNothing() {
        productionDashboardUrl();
        when(login.passwordMinLength()).thenReturn(Optional.of(8));
        check.onStart(null);
        assertEquals(0, warnings().size());

        when(login.passwordMinLength()).thenReturn(Optional.of(12));
        check.onStart(null);
        assertEquals(0, warnings().size());
    }

    @Test
    void httpsWithPasswordMinLengthUnsetWarnsNothing() {
        productionDashboardUrl();

        check.onStart(null);

        assertEquals(0, warnings().size());
    }

    @Test
    void httpsWithAllThreeFindingsWarnsThreeTimes() {
        productionDashboardUrl();
        when(demo.enabled()).thenReturn(true);
        when(swaggerUi.login()).thenReturn(true);
        when(login.passwordMinLength()).thenReturn(Optional.of(0));

        check.onStart(null);

        assertEquals(3, warnings().size());
    }

    @Test
    void localhostDashboardUrlWithAllThreeWarnsNothing() {
        when(dashboard.url()).thenReturn(Optional.of("http://localhost:8284"));
        when(demo.enabled()).thenReturn(true);
        when(swaggerUi.login()).thenReturn(true);
        when(login.passwordMinLength()).thenReturn(Optional.of(0));

        check.onStart(null);

        assertEquals(0, warnings().size());
    }

    // core-only deployment: no dashboard URL, even with an https Keycloak public URL and every risky setting set
    @Test
    void noDashboardUrlWarnsNothingEvenWithAnHttpsKeycloakPublicUrl() {
        when(dashboard.url()).thenReturn(Optional.empty());
        when(config.keycloakPublicUrl()).thenReturn(Optional.of("https://login.example.com"));
        when(demo.enabled()).thenReturn(true);
        when(swaggerUi.login()).thenReturn(true);
        when(login.passwordMinLength()).thenReturn(Optional.of(0));

        check.onStart(null);

        assertEquals(0, warnings().size());
    }

    private void productionDashboardUrl() {
        when(dashboard.url()).thenReturn(Optional.of("https://dashboard.example.com"));
    }

    private List<String> warnings() {
        // the JBoss LogManager behind SLF4J in this module uses its own Level instances (named WARN, not WARNING)
        return records.stream()
                .filter(r -> r.getLevel().getName().startsWith("WARN"))
                .map(LogRecord::getMessage)
                .toList();
    }
}
