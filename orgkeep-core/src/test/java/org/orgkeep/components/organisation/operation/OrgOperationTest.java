package org.orgkeep.components.organisation.operation;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.mockito.InjectSpy;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.keycloak.representations.idm.OrganizationRepresentation;
import org.mockito.Mockito;
import org.orgkeep.api.OrgMemberService;
import org.orgkeep.api.OrgService;
import org.orgkeep.api.RealmProvisioner;
import org.orgkeep.api.exceptions.ResourceBusyException;
import org.orgkeep.api.model.AddMemberRequest;
import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.OrgDetails;
import org.orgkeep.api.model.OrgOperation;
import org.orgkeep.api.model.OrgStatus;
import org.orgkeep.api.model.OrgOperationError;
import org.orgkeep.api.model.OrgOperationType;
import org.orgkeep.api.model.OrgSummary;
import org.orgkeep.fixtures.TestRealm;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import org.orgkeep.repository.keycloak.KeycloakUsers;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;

/**
 * Enabling and disabling an organisation in the background: the marker, the progress, the 409 rules, the retries, the
 * resumer and the stop at shutdown. The job runs on a pool thread of the application; a test holds it mid-way by
 * blocking the spy of KeycloakUsers.setEnabled (only on that thread, so the setup of the test is never held), to look
 * at the organisation while the job is running.
 * <p>
 * One realm for the class, each test creates its own orgs and deletes them (a pending operation would refuse the
 * deletion).
 */
@QuarkusTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OrgOperationTest {
    private static final String THREAD_PREFIX = "orgkeep-org-operation-";

    @Inject RealmProvisioner realmProvisioner;
    @Inject OrgService orgService;
    @Inject OrgMemberService memberService;
    @Inject OrgOperationRunner runner;
    @Inject OrgOperations operations;
    @InjectSpy KeycloakUsers users;
    @InjectSpy KeycloakOrgs orgs;

    private TestRealm testRealm;
    private final List<String> createdOrgs = new ArrayList<>();

    @BeforeAll
    void createRealm() {
        testRealm = TestRealm.create();
        realmProvisioner.ensureDefaults(testRealm.name());
    }

    @AfterEach
    void cleanUp() {
        // Quarkus resets the spies after this method: the stubs of the test must not make the cleanup fail
        Mockito.reset(users, orgs);
        runner.setStopping(false);
        for (String org : createdOrgs) {
            try {
                await().atMost(1, TimeUnit.MINUTES).until(() -> !operations.isRegistered(realm(), org));
                // a failed or interrupted marker does not refuse the deletion, a pending one does: resumed first
                runner.resumePending(realm(), true);
                await().atMost(1, TimeUnit.MINUTES).until(() -> orgService.get(realm(), org).operation() == null);
                orgService.delete(realm(), org);
            } catch (RuntimeException e) {
                // an org a test already deleted
            }
        }
        createdOrgs.clear();
    }

    @AfterAll
    void deleteRealm() {
        testRealm.close();
    }

    @Test
    void disableThenEnableConvergesAndClearsTheMarker() {
        String org = org("alpha", 3);
        List<String> members = memberIds(org);

        OrgDetails recorded = orgService.setEnabled(realm(), org, false);
        // the target is written with the marker before the answer
        assertFalse(recorded.enabled());
        awaitDone(org);
        assertTrue(members.stream().noneMatch(this::enabled));
        assertEquals(Set.of(), markerKeys(org));
        assertFalse(orgService.get(realm(), org).enabled());

        assertTrue(orgService.setEnabled(realm(), org, true).enabled());
        awaitDone(org);
        assertTrue(members.stream().allMatch(this::enabled));
        assertEquals(Set.of(), markerKeys(org));
    }

    @Test
    void whileTheJobRunsTheOrgShowsItsProgressAndRefusesOtherChanges() throws Exception {
        String org = org("beta", 3);
        Hold hold = holdSecondMember(memberIds(org));

        OrgDetails recorded = orgService.setEnabled(realm(), org, false);
        assertNotNull(recorded.operation(), "recorded before the answer");
        assertEquals(OrgOperationType.DISABLING, recorded.operation().type());
        hold.awaitInside();

        OrgOperation operation = orgService.get(realm(), org).operation();
        assertEquals(1, operation.done());
        assertEquals(3, operation.total());
        assertFalse(operation.failed());
        // org admins read the same operation on the status
        OrgStatus status = orgService.status(realm(), org);
        assertFalse(status.enabled());
        assertEquals(OrgOperationType.DISABLING, status.operation().type());
        assertEquals(1, status.operation().done());
        assertEquals(3, status.operation().total());
        // the job holds ORG X for the whole attempt: the generic 409 for the same or the opposite target and the deletion
        assertThrowsExactly(ResourceBusyException.class, () -> orgService.setEnabled(realm(), org, false));
        assertThrowsExactly(ResourceBusyException.class, () -> orgService.setEnabled(realm(), org, true));
        assertThrowsExactly(ResourceBusyException.class, () -> orgService.delete(realm(), org));
        assertThrowsExactly(ResourceBusyException.class, () -> memberService.add(realm(), org,
                new AddMemberRequest("late@acme.test", "Late", "Member")));
        // the list of the realm owner carries it too
        OrgSummary summary = orgService.list(realm(), org, null, null, null, 0, 10).items().getFirst();
        assertEquals(OrgOperationType.DISABLING, summary.operation().type());

        hold.release();
        awaitDone(org);
    }

    @Test
    void anOrgWaitingForASlotShowsAQueuedOperationAndRefusesAnotherCall() throws Exception {
        String first = org("first", 1);
        String second = org("second", 1);
        String third = org("third", 1);
        // concurrency is 2: two jobs held, the third waits in the queue
        Hold holdFirst = holdFirstMember(memberIds(first));
        Hold holdSecond = holdFirstMember(memberIds(second));
        Mockito.doAnswer(invocation -> {
            holdFirst.maybeHold(invocation.getArgument(1));
            holdSecond.maybeHold(invocation.getArgument(1));
            return invocation.callRealMethod();
        }).when(users).setEnabled(anyString(), anyString(), eq(false));

        orgService.setEnabled(realm(), first, false);
        orgService.setEnabled(realm(), second, false);
        holdFirst.awaitInside();
        holdSecond.awaitInside();
        orgService.setEnabled(realm(), third, false);

        OrgOperation queued = orgService.get(realm(), third).operation();
        assertEquals(OrgOperationType.DISABLING, queued.type());
        assertNull(queued.done());
        assertNull(queued.total());
        OrgStatus queuedStatus = orgService.status(realm(), third);
        assertEquals(OrgOperationType.DISABLING, queuedStatus.operation().type());
        assertNull(queuedStatus.operation().done());
        assertNull(queuedStatus.operation().total());
        // no lock yet: it is the marker that refuses the call, with its own message
        ResourceBusyException busy = assertThrowsExactly(ResourceBusyException.class,
                () -> orgService.setEnabled(realm(), third, true));
        assertEquals("The organisation is being enabled or disabled, try again later", busy.getMessage());
        assertThrowsExactly(ResourceBusyException.class, () -> orgService.delete(realm(), third));

        holdFirst.release();
        holdSecond.release();
        awaitDone(first);
        awaitDone(second);
        awaitDone(third);
        assertTrue(memberIds(third).stream().noneMatch(this::enabled));
    }

    @Test
    void aJobThatKeepsFailingGivesUpThenEitherTargetStartsANewOperation() {
        String org = org("gamma", 3);
        List<String> members = memberIds(org);
        failAlwaysOn(members.get(1));

        orgService.setEnabled(realm(), org, false);
        OrgOperation failed = awaitFailed(org);
        assertEquals(OrgOperationError.KEYCLOAK_ERROR, failed.error());
        assertTrue(failed.failedAt() > 0);
        OrgStatus failedStatus = orgService.status(realm(), org);
        assertTrue(failedStatus.operation().failed());
        assertEquals(OrgOperationError.KEYCLOAK_ERROR, failedStatus.operation().error());
        assertFalse(operations.isRegistered(realm(), org));
        assertTrue(markerKeys(org).contains(PendingOperation.FAILED_AT));

        // the same target again: a new operation, which converges once Keycloak answers
        Mockito.doCallRealMethod().when(users).setEnabled(anyString(), anyString(), eq(false));
        orgService.setEnabled(realm(), org, false);
        awaitDone(org);
        assertTrue(members.stream().noneMatch(this::enabled));
    }

    @Test
    void anOppositeCallAfterAFailureConverges() {
        String org = org("delta", 3);
        List<String> members = memberIds(org);
        failAlwaysOn(members.get(2));

        orgService.setEnabled(realm(), org, false);
        awaitFailed(org);

        Mockito.doCallRealMethod().when(users).setEnabled(anyString(), anyString(), eq(false));
        OrgDetails restarted = orgService.setEnabled(realm(), org, true);
        assertTrue(restarted.enabled());
        assertFalse(restarted.operation().failed(), "the failure is forgotten by the new operation");
        awaitDone(org);
        assertTrue(members.stream().allMatch(this::enabled));
    }

    @Test
    void aTransientFailureIsRetriedWithoutRecordingAFailure() {
        String org = org("epsilon", 3);
        List<String> members = memberIds(org);
        List<Boolean> failedSeen = new ArrayList<>();
        Mockito.doThrow(new WebApplicationException(500))
                .doCallRealMethod()
                .when(users).setEnabled(anyString(), anyString(), eq(false));

        orgService.setEnabled(realm(), org, false);
        await().atMost(1, TimeUnit.MINUTES).until(() -> {
            OrgOperation operation = orgService.get(realm(), org).operation();
            failedSeen.add(operation != null && operation.failed());
            return operation == null;
        });

        assertFalse(failedSeen.contains(true));
        assertTrue(members.stream().noneMatch(this::enabled));
        assertEquals(Set.of(), markerKeys(org));
    }

    @Test
    void aMemberDeletedDuringTheJobIsSkipped() {
        String org = org("zeta", 3);
        List<String> members = memberIds(org);
        String doomed = members.get(1);
        Mockito.doAnswer(invocation -> {
            if (invocation.getArgument(1).equals(doomed)) {
                // gone just before its turn: the real call then answers 404
                testRealm.resource().users().get(doomed).remove();
            }
            return invocation.callRealMethod();
        }).when(users).setEnabled(anyString(), anyString(), eq(false));
        // without the 404 skip the attempt fails and a retry lists the members again: counting the listings proves
        // that one attempt was enough
        Mockito.clearInvocations(orgs);

        orgService.setEnabled(realm(), org, false);
        awaitDone(org);

        assertFalse(enabled(members.get(0)));
        assertFalse(enabled(members.get(2)));
        assertEquals(Set.of(), markerKeys(org));
        Mockito.verify(orgs, Mockito.times(1)).members(anyString(), anyString());
    }

    @Test
    void anErrorInTheJobIsAFinalFailureAndARetryConverges() {
        String org = org("kappa", 3);
        List<String> members = memberIds(org);
        // an Error is not retried: the operation ends failed (UNEXPECTED) and the entry is not left registered,
        // otherwise every change would be refused with a 409 and the dashboard would show it in progress forever
        Mockito.doThrow(new LinkageError("simulated"))
                .doCallRealMethod()
                .when(users).setEnabled(anyString(), anyString(), eq(false));

        orgService.setEnabled(realm(), org, false);
        OrgOperation failed = awaitFailed(org);
        assertEquals(OrgOperationError.UNEXPECTED, failed.error());
        assertFalse(operations.isRegistered(realm(), org));

        // a new request (the retry) starts a new operation, which converges
        orgService.setEnabled(realm(), org, false);
        awaitDone(org);
        assertTrue(members.stream().noneMatch(this::enabled));
        assertEquals(Set.of(), markerKeys(org));
    }

    @Test
    void theResumerFindsAMarkerWrittenByHandAndSkipsAFailedOneAtTheEndOfAJob() {
        String org = org("eta", 3);
        List<String> members = memberIds(org);
        // what a crash, or an edit in the console, leaves: the org disabled with its marker, members still enabled
        writeMarker(org, OrgOperationType.DISABLING, false);
        assertTrue(members.stream().allMatch(this::enabled));

        runner.resumePending(realm());

        awaitDone(org);
        assertTrue(members.stream().noneMatch(this::enabled));

        // a failed marker: the end-of-job pass leaves it, the startup pass takes it up
        writeMarker(org, OrgOperationType.ENABLING, true);
        runner.resumePending(realm());
        assertFalse(operations.isRegistered(realm(), org));
        assertTrue(orgService.get(realm(), org).operation().failed());

        runner.resumePending(realm(), true);
        awaitDone(org);
        assertTrue(members.stream().allMatch(this::enabled));
    }

    @Test
    void stoppingLeavesTheMarkerAndTheNextStartResumes() throws Exception {
        String org = org("theta", 4);
        List<String> members = memberIds(org);
        Hold hold = holdSecondMember(members);

        orgService.setEnabled(realm(), org, false);
        hold.awaitInside();
        runner.setStopping(true);
        hold.release();

        await().atMost(1, TimeUnit.MINUTES).until(() -> !operations.isRegistered(realm(), org));
        OrgOperation left = orgService.get(realm(), org).operation();
        assertNotNull(left, "the marker stays");
        assertFalse(left.failed(), "a stop is not a failure");
        assertTrue(members.stream().anyMatch(this::enabled), "stopped before the last member");

        runner.setStopping(false);
        runner.resumePending(realm());
        awaitDone(org);
        assertTrue(members.stream().noneMatch(this::enabled));
    }

    @Test
    void theMarkerIsClearedOnlyIfItIsStillTheOneTheJobStartedWith() throws Exception {
        String org = org("iota", 2);
        Hold hold = holdSecondMember(memberIds(org));

        orgService.setEnabled(realm(), org, false);
        hold.awaitInside();
        // another operation recorded meanwhile (here by hand, the lock would refuse the call): new start date
        OrganizationRepresentation current = orgs.getByName(realm(), org);
        current.getAttributes().put(PendingOperation.STARTED_AT, List.of("42"));
        orgs.update(realm(), current);
        // no pass at the end of the job: the marker is looked at as the job left it
        runner.setStopping(true);
        hold.release();

        await().atMost(1, TimeUnit.MINUTES).until(() -> !operations.isRegistered(realm(), org));
        OrgOperation kept = orgService.get(realm(), org).operation();
        assertNotNull(kept);
        assertEquals(42, kept.startedAt());

        runner.setStopping(false);
        runner.resumePending(realm());
        awaitDone(org);
    }

    // ---- helpers

    private String realm() {
        return testRealm.name();
    }

    private String org(String name, int members) {
        orgService.create(realm(), new CreateOrgRequest(name, Set.of(), null, null));
        createdOrgs.add(name);
        for (int i = 1; i <= members; i++) {
            memberService.add(realm(), name, new AddMemberRequest(name + i + "@acme.test", "User" + i, "Test"));
        }
        return name;
    }

    private List<String> memberIds(String org) {
        String orgId = orgs.getByName(realm(), org).getId();
        return orgs.members(realm(), orgId).stream().map(member -> member.getId()).toList();
    }

    private boolean enabled(String userId) {
        return Boolean.TRUE.equals(testRealm.resource().users().get(userId).toRepresentation().isEnabled());
    }

    private Set<String> markerKeys(String org) {
        OrganizationRepresentation representation = orgs.getByName(realm(), org);
        Set<String> keys = new java.util.HashSet<>();
        if (representation.getAttributes() != null) {
            representation.getAttributes().keySet().stream()
                    .filter(key -> key.startsWith(PendingOperation.ATTRIBUTE)).forEach(keys::add);
        }
        return keys;
    }

    private void awaitDone(String org) {
        await().atMost(2, TimeUnit.MINUTES).pollInterval(50, TimeUnit.MILLISECONDS)
                .until(() -> orgService.get(realm(), org).operation() == null);
    }

    private OrgOperation awaitFailed(String org) {
        Supplier<OrgOperation> operation = () -> orgService.get(realm(), org).operation();
        await().atMost(2, TimeUnit.MINUTES).pollInterval(50, TimeUnit.MILLISECONDS)
                .until(() -> operation.get() != null && operation.get().failed());
        return operation.get();
    }

    /** The org disabled or enabled as the request would have left it, with a pending or a failed marker. */
    private void writeMarker(String org, OrgOperationType type, boolean failed) {
        OrganizationRepresentation representation = orgs.getByName(realm(), org);
        representation.setEnabled(type == OrgOperationType.ENABLING);
        PendingOperation.start(representation, type, 1_000);
        if (failed) {
            PendingOperation.fail(representation, OrgOperationError.UNEXPECTED, 2_000);
        }
        orgs.update(realm(), representation);
    }

    private void failAlwaysOn(String userId) {
        Mockito.doAnswer(invocation -> {
            if (invocation.getArgument(1).equals(userId)) {
                throw new WebApplicationException(500);
            }
            return invocation.callRealMethod();
        }).when(users).setEnabled(anyString(), anyString(), eq(false));
    }

    private Hold holdSecondMember(List<String> members) {
        Hold hold = new Hold(members.get(1));
        Mockito.doAnswer(invocation -> {
            hold.maybeHold(invocation.getArgument(1));
            return invocation.callRealMethod();
        }).when(users).setEnabled(anyString(), anyString(), eq(false));
        return hold;
    }

    private Hold holdFirstMember(List<String> members) {
        return new Hold(members.getFirst());
    }

    /** Blocks the job (a pool thread, never the test) just before it disables one given member. */
    private static final class Hold {
        private final String userId;
        private final CountDownLatch inside = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        Hold(String userId) {
            this.userId = userId;
        }

        void maybeHold(String candidate) {
            if (userId.equals(candidate) && Thread.currentThread().getName().startsWith(THREAD_PREFIX)) {
                inside.countDown();
                try {
                    release.await(60, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        void awaitInside() throws InterruptedException {
            assertTrue(inside.await(60, TimeUnit.SECONDS), "the job never reached the member");
        }

        void release() {
            release.countDown();
        }
    }
}
