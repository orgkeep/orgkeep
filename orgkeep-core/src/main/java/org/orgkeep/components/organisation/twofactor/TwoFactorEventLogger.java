package org.orgkeep.components.organisation.twofactor;

import io.quarkus.vertx.ConsumeEvent;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.slf4j.Slf4j;
import org.orgkeep.api.events.TwoFactorAllOrganisationsChanged;
import org.orgkeep.api.events.TwoFactorEnrolled;
import org.orgkeep.api.events.TwoFactorPolicyChanged;
import org.orgkeep.api.events.TwoFactorReset;

/**
 * Logs the second factor events. Besides the log, a consumer is what makes Quarkus register the codec of an event
 * type on the Vert.x event bus: without one, publishing it fails ("No message codec"). The audit trail will listen
 * to the same events.
 */
@Slf4j
@ApplicationScoped
public class TwoFactorEventLogger {

    @ConsumeEvent(TwoFactorPolicyChanged.ADDRESS)
    void onPolicyChanged(TwoFactorPolicyChanged event) {
        log.info("Two-factor policy of organisation '{}' in realm '{}': required={} enforced={} (by {}, {})",
                event.org(), event.realm(), event.required(), event.enforced(), event.by(), event.source());
    }

    @ConsumeEvent(TwoFactorAllOrganisationsChanged.ADDRESS)
    void onAllOrganisationsChanged(TwoFactorAllOrganisationsChanged event) {
        log.info("Two-factor authentication on all organisations of realm '{}': {} (by {})",
                event.realm(), event.allOrganisations(), event.by());
    }

    @ConsumeEvent(TwoFactorReset.ADDRESS)
    void onReset(TwoFactorReset event) {
        log.info("Second factor of member {} of organisation '{}' in realm '{}' reset (by {})",
                event.userId(), event.org(), event.realm(), event.by());
    }

    @ConsumeEvent(TwoFactorEnrolled.ADDRESS)
    void onEnrolled(TwoFactorEnrolled event) {
        log.info("Second factor of user {} in realm '{}' enrolled through the API (by {})",
                event.userId(), event.realm(), event.by());
    }
}
