package org.orgkeep.components.organisation.usergroup.team;

import org.orgkeep.api.CatalogService;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.ProductService;
import org.orgkeep.api.TeamService;
import org.orgkeep.api.UserGroupService;
import org.orgkeep.api.exceptions.MemberNotFoundException;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.exceptions.ResourceBusyException;
import org.orgkeep.api.exceptions.UserGroupNotFoundException;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.OrgClients;
import org.orgkeep.api.model.TeamManagerRoles;
import org.orgkeep.api.model.AssignProductRequest;
import org.orgkeep.api.model.CreateCatalogRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateProductRequest;
import org.orgkeep.api.model.CreateUserGroupRequest;
import org.orgkeep.api.model.GrantProductRequest;
import org.orgkeep.api.model.QuotaCycle;
import org.orgkeep.config.OrgkeepConfig;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockMode;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.ResourceLocks;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.repository.keycloak.KeycloakClients;
import org.orgkeep.repository.keycloak.KeycloakGroups;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.mockito.InjectSpy;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.representations.idm.GroupRepresentation;
import org.mockito.Mockito;
import org.mockito.stubbing.Answer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * The TEAM locks and the heavy operations on an org (#27), with real services against the Keycloak of Dev Services, in
 * one realm for the whole class. A lock belongs to a thread, so "another call in progress" is a second thread; the spy
 * on {@link KeycloakGroups} holds the first call at a precise point (a latch) while the test makes the second call.
 * <p>
 * Setup: the catalog "prod" with two simple products "a" and "b", assigned to the org "acme", which has two teams,
 * "ops" and "dev".
 * <p>
 * One realm for the whole class (@BeforeAll); the fixture is rebuilt before every test (@BeforeEach) and torn
 * down after it (@AfterEach).
 */
@Slf4j
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TeamLocksTest {
    private static final String CATALOG = "prod";
    private static final String ORG = "acme";

    @Inject OrgService orgService;
    @Inject CatalogService catalogService;
    @Inject ProductService productService;
    @Inject TeamService teamService;
    @Inject UserGroupService userGroupService;
    @Inject OrgMemberService memberService;
    @InjectSpy KeycloakOrgs orgs;
    @Inject KeycloakClients clients;
    @Inject ResourceLocks locks;
    @Inject OrgkeepConfig config;
    @InjectSpy KeycloakGroups groups;

    private TestRealm testRealm;

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
    }

    @BeforeEach
    void setUpFixture() {
        catalogService.create(realm(), new CreateCatalogRequest(CATALOG, "Production", null));
        orgService.create(realm(), new CreateOrgRequest(ORG, Set.of(), null, null));
        for (String product : new String[]{"a", "b"}) {
            productService.create(realm(), CATALOG, new CreateProductRequest(product, product, null));
            productService.assign(realm(), ORG, CATALOG, product, new AssignProductRequest(1000L, QuotaCycle.MONTHLY));
        }
        userGroupService.create(realm(), ORG, new CreateUserGroupRequest("ops"));
        userGroupService.create(realm(), ORG, new CreateUserGroupRequest("dev"));
    }

    @AfterEach
    void cleanUp() {
        try {
            try {
                orgService.delete(realm(), ORG);
            } catch (OrgNotFoundException ignored) {
                // not created by this test
            }
            for (var catalog : catalogService.list(realm())) {
                for (var product : productService.list(realm(), catalog.name())) {
                    productService.delete(realm(), catalog.name(), product.name());
                }
                catalogService.delete(realm(), catalog.name());
            }
        } catch (RuntimeException e) {
            // a spy stub armed by a failed test (Quarkus resets @InjectSpy after this method, not before) or a lock
            // still held by a thread the test did not wait for would otherwise fail every following test
            log.warn("Cleanup failed, recreating the test realm", e);
            testRealm.close();
            testRealm = TestRealm.create();
        }
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    // Two org admins on two different teams of the same org: ORG shared + TEAM exclusive on two keys, no waiting
    @Test
    void twoTeamsOfTheSameOrgDoNotWaitForEachOther() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        holdTheFirstWrite(inside, release);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> first = executor.submit(() -> grant("ops", "a"));
            assertTrue(inside.await(30, TimeUnit.SECONDS));

            // the call returns while the first one is still held on its latch: the second team did not wait for it
            grant("dev", "b");
            assertFalse(first.isDone(), "the first write should still be held");
            assertNotNull(teamAttributes("dev").get("grant:prod:b"));

            release.countDown();
            first.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
        assertNotNull(teamAttributes("ops").get("grant:prod:a"));
    }

    // The bug of #27: two products given to the same team at once. The second waits less than max-wait for the
    // first, then reads the attributes the first wrote: both choices are kept
    @Test
    void twoProductsGivenToTheSameTeamAreBothKept() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        holdTheFirstWrite(inside, release);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = executor.submit(() -> grant("ops", "a"));
            assertTrue(inside.await(30, TimeUnit.SECONDS));
            Future<?> second = executor.submit(() -> grant("ops", "b"));
            Thread.sleep(500);
            release.countDown();

            first.get(30, TimeUnit.SECONDS);
            second.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
        Map<String, List<String>> attributes = teamAttributes("ops");
        assertNotNull(attributes.get("grant:prod:a"));
        assertNotNull(attributes.get("grant:prod:b"));
    }

    // Held for longer than max-wait (2 s by default): the second is refused, the first choice is intact
    @Test
    void secondWriteOnTheSameTeamIsRefusedWhenTheFirstTakesTooLong() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        holdTheFirstWrite(inside, release);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> first = executor.submit(() -> grant("ops", "a"));
            assertTrue(inside.await(30, TimeUnit.SECONDS));

            assertThrowsExactly(ResourceBusyException.class, () -> grant("ops", "b"));

            release.countDown();
            first.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
        Map<String, List<String>> attributes = teamAttributes("ops");
        assertNotNull(attributes.get("grant:prod:a"));
        assertNull(attributes.get("grant:prod:b"));
    }

    // Giving a product on one team holds ORG shared + that TEAM only: it must not rewrite the other teams from a
    // snapshot. "dev" is made stale (its pool attribute removed) and stays so after "ops" is written
    @Test
    void grantingAProductDoesNotRealignTheOtherTeams() {
        grant("dev", "a");
        String devId = testRealm.resource().getGroupByPath("/" + ORG + "/user-groups/dev").getId();
        Map<String, List<String>> stale = new HashMap<>(teamAttributes("dev"));
        assertNotNull(stale.remove("prod.a.quotas"));
        groups.replaceAttributes(realm(), devId, stale);

        grant("ops", "a");

        assertNull(teamAttributes("dev").get("prod.a.quotas"));
        assertNotNull(teamAttributes("ops").get("prod.a.quotas"));
    }

    // A renegotiation holds the org exclusively: a team write of the org is refused after max-wait
    @Test
    void teamWriteIsRefusedWhileTheOrgIsRenegotiated() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        holdTheFirstWrite(inside, release);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            // a is already assigned: this is a renegotiation, whose first write is the assignment group
            Future<?> renegotiation = executor.submit(() -> productService.assign(realm(), ORG, CATALOG, "a",
                    new AssignProductRequest(2000L, QuotaCycle.MONTHLY)));
            assertTrue(inside.await(30, TimeUnit.SECONDS));

            assertThrowsExactly(ResourceBusyException.class, () -> grant("ops", "b"));
            assertThrowsExactly(ResourceBusyException.class,
                    () -> userGroupService.create(realm(), ORG, new CreateUserGroupRequest("qa")));

            release.countDown();
            renegotiation.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
        assertNull(teamAttributes("ops").get("grant:prod:b"));
    }

    // The other way round: a team write holds the org shared, the renegotiation and the unassignment (a single
    // immediate try) are refused at once
    @Test
    void renegotiationAndUnassignAreRefusedAtOnceWhileATeamIsWritten() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        holdTheFirstWrite(inside, release);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> write = executor.submit(() -> grant("ops", "a"));
            assertTrue(inside.await(30, TimeUnit.SECONDS));

            long start = System.nanoTime();
            assertThrowsExactly(ResourceBusyException.class, () -> productService.assign(realm(), ORG, CATALOG, "a",
                    new AssignProductRequest(2000L, QuotaCycle.MONTHLY)));
            assertThrowsExactly(ResourceBusyException.class, () -> productService.unassign(realm(), ORG, CATALOG, "b"));
            // a call that waited would have taken at least max-wait
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < maxWaitMillis(), "the refusal waited");

            release.countDown();
            write.get(30, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
        // nothing was changed by the refused calls
        assertEquals(1000L, productService.listAssigned(realm(), ORG).stream()
                .filter(product -> "a".equals(product.product())).findFirst().orElseThrow().quota());
        assertEquals(2, productService.listAssigned(realm(), ORG).size());
    }

    // Every write on a team is refused while another change holds the team: the group is not created, deleted or
    // written meanwhile
    @Test
    void writesOnATeamAreRefusedWhileTheTeamIsLocked() throws Exception {
        grant("ops", "a");
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (LockHolder holder = new LockHolder(executor, LockRequest.team(realm(), ORG, "ops", LockMode.EXCLUSIVE))) {
            assertThrowsExactly(ResourceBusyException.class, () -> grant("ops", "b"));
            assertThrowsExactly(ResourceBusyException.class,
                    () -> teamService.revokeProduct(realm(), ORG, "ops", CATALOG, "a"));
            assertThrowsExactly(ResourceBusyException.class,
                    () -> teamService.grantCatalogRole(realm(), ORG, "ops", CATALOG, "any"));
            assertThrowsExactly(ResourceBusyException.class,
                    () -> teamService.revokeCatalogRole(realm(), ORG, "ops", CATALOG, "any"));
            assertThrowsExactly(ResourceBusyException.class,
                    () -> userGroupService.delete(realm(), ORG, "ops"));
            assertThrowsExactly(ResourceBusyException.class,
                    () -> userGroupService.create(realm(), ORG, new CreateUserGroupRequest("ops")));
            assertNotNull(teamAttributes("ops").get("grant:prod:a"));
        } finally {
            executor.shutdownNow();
        }
        // released: the same call goes through
        teamService.revokeProduct(realm(), ORG, "ops", CATALOG, "a");
    }

    // The heavy operations on the org take a single try: refused at once while another change holds the org
    @Test
    void assignAndUnassignAreRefusedAtOnceWhileTheOrgIsLocked() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (LockHolder holder = new LockHolder(executor, LockRequest.org(realm(), ORG, LockMode.SHARED))) {
            long start = System.nanoTime();
            assertThrowsExactly(ResourceBusyException.class, () -> productService.assign(realm(), ORG, CATALOG, "a",
                    new AssignProductRequest(5L, QuotaCycle.DAILY)));
            assertThrowsExactly(ResourceBusyException.class, () -> productService.unassign(realm(), ORG, CATALOG, "a"));
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < maxWaitMillis(), "the refusal waited");
        } finally {
            executor.shutdownNow();
        }
        productService.unassign(realm(), ORG, CATALOG, "a");
    }

    private long maxWaitMillis() {
        return config.locks().maxWait().toMillis();
    }

    // naming a manager waits for the team lock like the other short writes: the team deleted while it waits answers 404
    // (the group is deleted straight in Keycloak: the deletion of the service holds the lock itself)
    @Test
    void addManagerWaitsForATeamDeletionAndAnswers404() throws Exception {
        String userId = memberService.add(realm(), ORG, new AddMemberRequest("bob@acme.test", "Bob", "Smith")).id();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try (LockHolder holder = new LockHolder(executor, LockRequest.team(realm(), ORG, "ops", LockMode.EXCLUSIVE))) {
            Future<?> naming = executor.submit(() -> userGroupService.addManager(realm(), ORG, "ops", userId));
            testRealm.resource().groups().group(testRealm.resource().getGroupByPath("/acme/user-groups/ops").getId()).remove();
            holder.close();
            ExecutionException failure = assertThrowsExactly(ExecutionException.class, () -> naming.get(30, TimeUnit.SECONDS));
            assertInstanceOf(UserGroupNotFoundException.class, failure.getCause());
        } finally {
            executor.shutdownNow();
        }
    }

    // the member leaves the org while the naming waits for the user lock: under the lock the membership is read
    // again, so the role never ends up on a user who is no longer a member (the removal revoked what they held)
    @Test
    void addManagerConcurrentWithTheRemovalFromTheOrgNeverLeavesTheRoleOnANonMember() throws Exception {
        String userId = memberService.add(realm(), ORG, new AddMemberRequest("bob@acme.test", "Bob", "Smith")).id();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try (LockHolder holder = new LockHolder(executor, LockRequest.userById(realm(), userId, LockMode.EXCLUSIVE))) {
            // the first membership read is the naming's cheap check: once it ran, the thread goes on to wait for the lock
            CountDownLatch pastCheapChecks = new CountDownLatch(1);
            Mockito.doAnswer(invocation -> {
                Object result = invocation.callRealMethod();
                pastCheapChecks.countDown();
                return result;
            }).doCallRealMethod().when(orgs).isMember(anyString(), anyString(), anyString());
            Future<?> naming = executor.submit(() -> userGroupService.addManager(realm(), ORG, "ops", userId));
            assertTrue(pastCheapChecks.await(30, TimeUnit.SECONDS));
            orgs.removeMember(realm(), orgs.getByName(realm(), ORG).getId(), userId);
            holder.close();
            ExecutionException failure = assertThrowsExactly(ExecutionException.class, () -> naming.get(30, TimeUnit.SECONDS));
            assertInstanceOf(MemberNotFoundException.class, failure.getCause());
        } finally {
            executor.shutdownNow();
        }
        String clientUuid = clients.findUuid(realm(), OrgClients.clientId(ORG)).orElseThrow();
        assertTrue(clients.directRolesOf(realm(), clientUuid, userId)
                .stream().noneMatch(role -> role.startsWith(TeamManagerRoles.PREFIX)));
    }

    private String realm() {
        return testRealm.name();
    }

    private void grant(String team, String product) {
        teamService.grantProduct(realm(), ORG, team, CATALOG, product, GrantProductRequest.allFeatures());
    }

    private Map<String, List<String>> teamAttributes(String team) {
        return testRealm.resource().getGroupByPath("/" + ORG + "/user-groups/" + team).getAttributes();
    }

    /**
     * Holds the first write of a group attribute until the latch is released (later calls are not held). Stubbed
     * on the representation-based overload of {@code replaceAttributes} (#57): every held write exercised by these
     * tests goes through it now, be it a team write or the first write of a renegotiation (the assignment group).
     */
    private void holdTheFirstWrite(CountDownLatch inside, CountDownLatch release) {
        Answer<Object> hold = invocation -> {
            inside.countDown();
            release.await();
            return invocation.callRealMethod();
        };
        Mockito.doAnswer(hold).doCallRealMethod()
                .when(groups).replaceAttributes(anyString(), any(GroupRepresentation.class), any());
    }

    /** Takes a lock on its own thread and keeps it until closed, so the test thread really finds it held. */
    private final class LockHolder implements AutoCloseable {
        private final CountDownLatch release = new CountDownLatch(1);
        private final Future<?> held;

        LockHolder(ExecutorService executor, LockRequest request) throws Exception {
            CountDownLatch taken = new CountDownLatch(1);
            held = executor.submit(() -> {
                try (HeldLocks ignored = locks.acquire(request)) {
                    taken.countDown();
                    release.await();
                }
                return null;
            });
            assertTrue(taken.await(30, TimeUnit.SECONDS));
        }

        @Override
        public void close() throws Exception {
            release.countDown();
            held.get(30, TimeUnit.SECONDS);
        }
    }
}
