package org.orgkeep.components.organisation.operation;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.admin.client.CreatedResponseUtil;
import org.keycloak.representations.idm.UserRepresentation;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.OrgOperation;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.repository.keycloak.KeycloakOrgs;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A large organisation (1 000 members) disabled then enabled, with the progress growing. Slow (minutes): tagged, and
 * left out of the default build. Run it with {@code mvn verify -pl orgkeep-core -Dtest.excludedGroups=none
 * -Dtest=OrgOperationLargeTest}.
 */
@Tag("slow")
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OrgOperationLargeTest {
    private static final String ORG = "large";
    private static final int MEMBERS = 1_000;

    @Inject RealmProvisioner realmProvisioner;
    @Inject OrgService orgService;
    @Inject KeycloakOrgs orgs;

    private TestRealm testRealm;
    private String orgId;

    @BeforeAll
    void createOrgWithManyMembers() throws Exception {
        testRealm = TestRealm.create();
        realmProvisioner.ensureDefaults(testRealm.name());
        orgService.create(testRealm.name(), new CreateOrgRequest(ORG, Set.of(), null, null));
        orgId = orgs.getByName(testRealm.name(), ORG).getId();

        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            List<Future<?>> created = new ArrayList<>();
            for (int i = 0; i < MEMBERS; i++) {
                String username = "user" + i;
                created.add(pool.submit(() -> {
                    UserRepresentation user = new UserRepresentation();
                    user.setUsername(username);
                    user.setEnabled(true);
                    try (Response response = testRealm.resource().users().create(user)) {
                        String userId = CreatedResponseUtil.getCreatedId(response);
                        orgs.addMember(testRealm.name(), orgId, userId);
                    }
                }));
            }
            for (Future<?> future : created) {
                future.get();
            }
        } finally {
            pool.shutdown();
        }
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    @Test
    void aThousandMembersAreDisabledThenEnabledAndTheProgressGrows() {
        orgService.setEnabled(testRealm.name(), ORG, false);
        converge(false);
        orgService.setEnabled(testRealm.name(), ORG, true);
        converge(true);
    }

    private void converge(boolean enabled) {
        List<Integer> doneSeen = new ArrayList<>();
        await().atMost(30, TimeUnit.MINUTES).pollInterval(500, TimeUnit.MILLISECONDS).until(() -> {
            OrgOperation operation = orgService.get(testRealm.name(), ORG).operation();
            if (operation != null && operation.done() != null) {
                doneSeen.add(operation.done());
            }
            return operation == null;
        });
        assertTrue(doneSeen.stream().anyMatch(done -> done > 0 && done < MEMBERS), "progress seen: " + doneSeen);
        long enabledCount = testRealm.resource().users().list(0, MEMBERS + 10).stream()
                .filter(user -> Boolean.TRUE.equals(user.isEnabled())).count();
        assertEquals(enabled ? MEMBERS : 0, enabledCount);
    }
}
