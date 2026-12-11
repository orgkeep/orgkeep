package org.orgkeep.fixtures;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateOrgResponse;
import org.orgkeep.api.model.OrgDetails;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;

/**
 * The organisation service of the tests that only need an enabled or disabled organisation as a starting point:
 * enabling or disabling returns once the background job is done, as the call did before it became asynchronous.
 * Not a bean of the application (it does not implement OrgService): tests inject it by its own type.
 * <p>
 * A job that gave up (operation.failed) is reported as an IllegalStateException.
 */
@ApplicationScoped
public class SyncOrgService {
    private static final Duration TIMEOUT = Duration.ofMinutes(2);

    @Inject OrgService orgService;

    public CreateOrgResponse create(String realm, CreateOrgRequest request) {
        return orgService.create(realm, request);
    }

    public void delete(String realm, String orgName) {
        orgService.delete(realm, orgName);
    }

    public OrgDetails get(String realm, String orgName) {
        return orgService.get(realm, orgName);
    }

    /** Records the operation, then waits until the organisation has none any more. */
    public OrgDetails setEnabled(String realm, String orgName, boolean enabled) {
        orgService.setEnabled(realm, orgName, enabled);
        return awaitDone(realm, orgName);
    }

    /** Waits until the organisation has no operation, whoever started it. */
    public OrgDetails awaitDone(String realm, String orgName) {
        OrgDetails[] last = new OrgDetails[1];
        await().atMost(TIMEOUT.toSeconds(), TimeUnit.SECONDS).pollInterval(50, TimeUnit.MILLISECONDS).until(() -> {
            last[0] = orgService.get(realm, orgName);
            return last[0].operation() == null || last[0].operation().failed();
        });
        if (last[0].operation() != null) {
            throw new IllegalStateException("The operation on '" + orgName + "' failed: " + last[0].operation().error());
        }
        return last[0];
    }
}
