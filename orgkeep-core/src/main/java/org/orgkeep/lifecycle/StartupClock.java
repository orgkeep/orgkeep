package org.orgkeep.lifecycle;

import java.time.Instant;

/**
 * The current instant, as a one-method interface so a test can replace it with a fake that does not really wait.
 * Used by {@link OnPremiseBootstrap} to bound the startup retry of the Keycloak probe.
 */
interface StartupClock {
    Instant now();

    static StartupClock system() {
        return Instant::now;
    }
}
