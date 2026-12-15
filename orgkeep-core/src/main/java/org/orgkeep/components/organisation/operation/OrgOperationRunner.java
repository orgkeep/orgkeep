package org.orgkeep.components.organisation.operation;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.interceptor.Interceptor;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.WebApplicationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.OrganizationRepresentation;
import org.orgkeep.api.exceptions.ResourceBusyException;
import org.orgkeep.api.model.OrgOperationError;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockMode;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.ResourceLocks;
import org.orgkeep.config.OrgkeepConfig;
import org.orgkeep.repository.keycloak.KeycloakCallFailedException;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import org.orgkeep.repository.keycloak.KeycloakUnreachableException;
import org.orgkeep.util.LogSafe;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs the enables and disables of organisations in the background: one bounded pool for every organisation
 * (orgkeep.organisations.operations.concurrency), at most one job per organisation (the {@link OrgOperations}
 * registry). The durable queue is the marker on the Keycloak organisation: the resumer finds it again at startup and
 * at the end of each job.
 * <p>
 * Each attempt takes the ORG exclusive lock on its own pool thread (a lock belongs to the thread that took it) and
 * holds it for the whole attempt. A failed attempt is retried after the next of
 * orgkeep.organisations.operations.retry-delays, scheduled on a separate thread: a pool thread never sleeps. After
 * the last retry the failure is written on the marker and the job stops.
 * <p>
 * No CDI request context is needed on these threads: the job only uses the singleton admin client and
 * application-scoped beans, and the realm is a parameter. For one instance of the core, like the locks.
 */
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class OrgOperationRunner {
    private static final Duration SHUTDOWN_WAIT = Duration.ofSeconds(10);
    private static final Duration DEFAULT_DELAY = Duration.ofSeconds(10);
    private static final int PAGE_SIZE = 100;

    private final OrgOperations operations;
    private final OrgStatusJob job;
    private final ResourceLocks locks;
    private final KeycloakOrgs orgs;
    private final OrgkeepConfig config;

    private ExecutorService pool;
    private ScheduledExecutorService scheduler;
    private List<Duration> retryDelays;
    private volatile boolean stopping;
    private final AtomicInteger poolThreads = new AtomicInteger();

    @PostConstruct
    void init() {
        OrgkeepConfig.Organisations.Operations settings = config.organisations().operations();
        if (settings.concurrency() < 1) {
            throw new IllegalStateException("orgkeep.organisations.operations.concurrency must be at least 1");
        }
        retryDelays = List.copyOf(settings.retryDelays());
        pool = Executors.newFixedThreadPool(settings.concurrency(),
                task -> new Thread(task, "orgkeep-org-operation-" + poolThreads.incrementAndGet()));
        scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "orgkeep-org-operation-retry");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** Queues the operation recorded on the marker of this organisation. A no-op if this instance already has one for it. */
    public void submit(String realm, String org) {
        submit(realm, org, false);
    }

    private void submit(String realm, String org, boolean resumeFailed) {
        OrgOperations.RunningOperation operation = operations.register(realm, org, resumeFailed);
        if (operation == null) {
            log.debug("Organisation '{}' of realm '{}' already has an operation on this instance", LogSafe.of(org),
                    LogSafe.of(realm));
            return;
        }
        try {
            pool.execute(() -> attempt(operation, 0));
        } catch (RejectedExecutionException e) {
            operations.remove(realm, org);
            log.info("Shutting down: the operation on organisation '{}' will be resumed at next start",
                    LogSafe.of(org));
        }
    }

    /** The end-of-job pass: pending markers not in memory are queued, failed ones are left alone. */
    public void resumePending(String realm) {
        resumePending(realm, false);
    }

    /**
     * Searches the organisations marked disabling, then enabling, and queues those this instance does not run.
     * Never throws: it runs at startup and after a job, a failure to search only delays the resume.
     */
    public void resumePending(String realm, boolean includeFailed) {
        if (stopping) {
            return;
        }
        try {
            for (String value : List.of("disabling", "enabling")) {
                String query = PendingOperation.ATTRIBUTE + ":\"" + value + "\"";
                int first = 0;
                List<OrganizationRepresentation> page;
                do {
                    page = orgs.search(realm, null, query, first, PAGE_SIZE, true);
                    for (OrganizationRepresentation org : page) {
                        if (PendingOperation.isFailed(org) && !includeFailed) {
                            continue;
                        }
                        if (!operations.isRegistered(realm, org.getName())) {
                            log.info("Resuming operation {} on organisation '{}' of realm '{}'", value,
                                    LogSafe.of(org.getName()), LogSafe.of(realm));
                            submit(realm, org.getName(), includeFailed);
                        }
                    }
                    first += PAGE_SIZE;
                } while (page.size() == PAGE_SIZE);
            }
        } catch (RuntimeException e) {
            log.error("Looking for pending organisation operations in realm '{}' failed", LogSafe.of(realm), e);
        }
    }

    /**
     * After the realm exists (OnPremiseBootstrap observes at the default priority, this one runs after it). Without
     * orgkeep.realm-name the REST API is not served: nothing to resume.
     */
    void onStart(@Observes @Priority(Interceptor.Priority.APPLICATION + 600) StartupEvent ev) {
        config.realmName().ifPresent(realm -> resumePending(realm, true));
    }

    /**
     * Stops the jobs between two members and cancels the retries. The markers stay: the next start resumes, and a hard
     * kill is safe for the same reason.
     */
    void onShutdown(@Observes ShutdownEvent ev) {
        stopping = true;
        scheduler.shutdownNow();
        pool.shutdownNow();
        try {
            if (!pool.awaitTermination(SHUTDOWN_WAIT.toSeconds(), TimeUnit.SECONDS)) {
                log.warn("Organisation operations still running after {}s, left for the next start",
                        SHUTDOWN_WAIT.toSeconds());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** For the tests, which stop a job mid-way. */
    void setStopping(boolean stopping) {
        this.stopping = stopping;
    }

    private void attempt(OrgOperations.RunningOperation operation, int attempt) {
        String realm = operation.realm();
        String org = operation.org();
        if (stopping) {
            operations.remove(realm, org);
            return;
        }
        HeldLocks held;
        try {
            held = locks.acquire(LockRequest.org(realm, org, LockMode.EXCLUSIVE));
        } catch (ResourceBusyException e) {
            // another change holds the org: postponed by the first delay, not counted as a retry
            log.debug("Organisation '{}' busy, operation postponed", LogSafe.of(org));
            operation.state(OrgOperations.State.WAITING_RETRY);
            later(operation, attempt, firstDelay(), false);
            return;
        }
        try (held) {
            operation.state(OrgOperations.State.RUNNING);
            operation.reset();
            log.info("Operation on organisation '{}' of realm '{}': attempt {}", LogSafe.of(org), LogSafe.of(realm),
                    attempt + 1);
            OrgStatusJob.Result result = job.run(realm, org, operation.resumeFailed() && attempt == 0, operation,
                    () -> stopping);
            operations.remove(realm, org);
            if (result != OrgStatusJob.Result.STOPPED) {
                held.close();
                resumePending(realm);
            }
        } catch (RuntimeException e) {
            if (stopping) {
                log.info("Operation on organisation '{}' interrupted by the shutdown, resumed at next start",
                        LogSafe.of(org));
                operations.remove(realm, org);
                return;
            }
            log.error("Attempt {} of the operation on organisation '{}' of realm '{}' failed", attempt + 1,
                    LogSafe.of(org), LogSafe.of(realm), e);
            held.close();
            if (attempt < retryDelays.size()) {
                operation.state(OrgOperations.State.WAITING_RETRY);
                later(operation, attempt, retryDelays.get(attempt), true);
            } else {
                giveUp(operation, classify(e));
            }
        } catch (Error e) {
            // An Error (out of memory, a linkage problem...) is not retried: it is a final failure. The marker is
            // marked failed (a pending marker with no job would answer 409 and show "in progress" until a restart),
            // the entry is removed and the user can retry. The lock is already released by the try-with-resources, so
            // giveUp can take ORG X again; the resumer skips failed markers, so a persistent Error does not loop.
            // Logged, not rethrown: a rethrown Error would only reach the uncaught handler of the pool thread.
            log.error("Operation on organisation '{}' of realm '{}' aborted by an error", LogSafe.of(org),
                    LogSafe.of(realm), e);
            giveUp(operation, OrgOperationError.UNEXPECTED);
        }
    }

    private void later(OrgOperations.RunningOperation operation, int attempt, Duration delay, boolean counted) {
        int next = counted ? attempt + 1 : attempt;
        try {
            scheduler.schedule(() -> pool.execute(() -> attempt(operation, next)), delay.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            operations.remove(operation.realm(), operation.org());
        }
    }

    private Duration firstDelay() {
        return retryDelays.isEmpty() ? DEFAULT_DELAY : retryDelays.getFirst();
    }

    /** The retries are used up: the failure is written on the marker, under the lock (short wait), and the job stops. */
    private void giveUp(OrgOperations.RunningOperation operation, OrgOperationError error) {
        String realm = operation.realm();
        String org = operation.org();
        try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, org, LockMode.EXCLUSIVE))) {
            job.recordFailure(realm, org, error);
            log.error("Operation on organisation '{}' of realm '{}' gave up ({})", LogSafe.of(org), LogSafe.of(realm),
                    error);
        } catch (ResourceBusyException e) {
            log.error("Operation on organisation '{}' of realm '{}' gave up but the organisation is busy: "
                    + "the marker is left pending, the next pass retries", LogSafe.of(org), LogSafe.of(realm));
        } catch (RuntimeException e) {
            log.error("Operation on organisation '{}' of realm '{}' gave up and the failure could not be recorded",
                    LogSafe.of(org), LogSafe.of(realm), e);
        } finally {
            operations.remove(realm, org);
        }
        resumePending(realm);
    }

    static OrgOperationError classify(Throwable e) {
        if (e instanceof WebApplicationException || e instanceof ProcessingException
                || e instanceof KeycloakUnreachableException || e instanceof KeycloakCallFailedException) {
            return OrgOperationError.KEYCLOAK_ERROR;
        }
        return OrgOperationError.UNEXPECTED;
    }
}
