package org.orgkeep.components.organisation.operation;

import jakarta.enterprise.context.ApplicationScoped;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The operations this instance queues or runs, one per organisation at most, and their progress. In memory only: the
 * durable state is the marker on the organisation (see {@link PendingOperation}), the progress restarts from 0 after
 * a restart.
 */
@ApplicationScoped
public class OrgOperations {
    public enum State { QUEUED, RUNNING, WAITING_RETRY }

    /** What a caller shows: null done and total while this instance does not run the operation yet. */
    public record Counts(Integer done, Integer total) {
    }

    /** One operation of this instance, and what the job tells about its progress. */
    public static final class RunningOperation implements OrgStatusJob.Progress {
        private final String realm;
        private final String org;
        private final boolean resumeFailed;
        private volatile State state = State.QUEUED;
        private final AtomicInteger done = new AtomicInteger();
        private volatile Integer total;

        RunningOperation(String realm, String org, boolean resumeFailed) {
            this.realm = realm;
            this.org = org;
            this.resumeFailed = resumeFailed;
        }

        public String realm() {
            return realm;
        }

        public String org() {
            return org;
        }

        /** True for the first attempt of an operation found failed at startup: its failure is cleared. */
        public boolean resumeFailed() {
            return resumeFailed;
        }

        public State state() {
            return state;
        }

        void state(State state) {
            this.state = state;
        }

        /** A new attempt starts over: it reads everything again. */
        void reset() {
            done.set(0);
            total = null;
        }

        @Override
        public void restart() {
            reset();
        }

        @Override
        public void total(int total) {
            this.total = total;
        }

        @Override
        public void step() {
            done.incrementAndGet();
        }
    }

    private final ConcurrentMap<String, RunningOperation> operations = new ConcurrentHashMap<>();

    private static String key(String realm, String org) {
        return realm + "/" + org;
    }

    /** @return the new entry, null if this organisation already has one (the running job re-reads the marker) */
    RunningOperation register(String realm, String org, boolean resumeFailed) {
        RunningOperation operation = new RunningOperation(realm, org, resumeFailed);
        return operations.putIfAbsent(key(realm, org), operation) == null ? operation : null;
    }

    void remove(String realm, String org) {
        operations.remove(key(realm, org));
    }

    public boolean isRegistered(String realm, String org) {
        return operations.containsKey(key(realm, org));
    }

    /** null when this instance does not run the operation yet (queued, or not registered). */
    public Counts progress(String realm, String org) {
        RunningOperation operation = operations.get(key(realm, org));
        if (operation == null || operation.state == State.QUEUED) {
            return null;
        }
        return new Counts(operation.done.get(), operation.total);
    }

    public int size() {
        return operations.size();
    }
}
