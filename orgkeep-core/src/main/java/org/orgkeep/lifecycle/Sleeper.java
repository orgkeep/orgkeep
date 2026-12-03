package org.orgkeep.lifecycle;

import java.time.Duration;

/**
 * Waits for the given duration, as a one-method interface so a test can replace it with one that does not
 * really wait. Used by {@link OnPremiseBootstrap} to back off between retries of the Keycloak probe.
 */
interface Sleeper {
    void sleep(Duration duration) throws InterruptedException;

    static Sleeper system() {
        return duration -> Thread.sleep(duration.toMillis());
    }
}
