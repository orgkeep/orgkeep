package org.orgkeep.components.organisation.operation;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.WebApplicationException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.MemberRepresentation;
import org.keycloak.representations.idm.OrganizationRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.model.OrgOperationError;
import org.orgkeep.api.model.OrgOperationType;
import org.orgkeep.components.organisation.member.DisabledMembers;
import org.orgkeep.components.organisation.member.MemberEligibility;
import org.orgkeep.components.organisation.suspension.SuspensionAttributes;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import org.orgkeep.repository.keycloak.KeycloakUsers;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Converges an organisation and its members to the target of its marker (see {@link PendingOperation}): the work
 * that used to run inside the request of PUT .../enabled. One attempt per call, under the ORG exclusive lock taken
 * by the caller (OrgOperationRunner) on its own thread.
 * <p>
 * Every step is idempotent, an attempt reads everything again: after a failure half way, a new attempt finishes the
 * job. Forward only, never a rollback.
 * <p>
 * The marker is the target at the start of each attempt: "enabled" is written again if it differs. One exception,
 * decided: a disable written in the Keycloak console while an enabling runs wins. The final re-read of enable sees
 * it, the members are disabled again, the marker is cleared and the org stays disabled.
 */
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class OrgStatusJob {
    private static final int LOG_EVERY = 500;

    private final KeycloakOrgs orgs;
    private final KeycloakUsers users;
    private final MemberEligibility eligibility;

    /** What the job tells about its progress: the total once the members are listed, then one step per member. */
    public interface Progress {
        void total(int total);

        void step();

        /** Starts the count again (done and total), when the job turns to another pass over the members. */
        void restart();
    }

    public enum Result {
        /** The organisation converged and the marker is cleared. */
        DONE,
        /** Nothing to do: the organisation is gone, or it has no marker (or a failed or unknown one). */
        DROPPED,
        /** Stopped between two members at shutdown: the marker stays, the next start resumes. */
        STOPPED
    }

    /**
     * One attempt. A failed marker is only taken up when resumeFailed (the first attempt after a restart): its failure
     * is cleared and its start date set to now.
     *
     * @throws RuntimeException any failure but a member that no longer exists (skipped with a WARN)
     */
    public Result run(String realm, String orgName, boolean resumeFailed, Progress progress, BooleanSupplier stopRequested) {
        OrganizationRepresentation org;
        try {
            org = orgs.getByName(realm, orgName);
        } catch (OrgNotFoundException e) {
            log.warn("Organisation '{}' of realm '{}' no longer exists: its operation is dropped", orgName, realm);
            return Result.DROPPED;
        }
        if (PendingOperation.unknown(org)) {
            log.warn("Organisation '{}' of realm '{}' has an unknown pending operation value: ignored", orgName, realm);
            return Result.DROPPED;
        }
        if (PendingOperation.isFailed(org)) {
            if (!resumeFailed) {
                return Result.DROPPED;
            }
            PendingOperation.restart(org, Instant.now().getEpochSecond());
            orgs.update(realm, org);
        }
        Optional<PendingOperation.Marker> marker = PendingOperation.marker(org);
        if (marker.isEmpty()) {
            return Result.DROPPED;
        }

        long start = System.nanoTime();
        Counter counter = new Counter(progress, orgName, realm, marker.get().type());
        boolean done = marker.get().type() == OrgOperationType.DISABLING
                ? disable(realm, orgName, marker.get(), counter, stopRequested)
                : enable(realm, orgName, marker.get(), counter, stopRequested);
        if (!done) {
            log.info("Operation {} on organisation '{}' of realm '{}' stopped after {} member(s), resumed at next start",
                    marker.get().type(), orgName, realm, counter.done);
            return Result.STOPPED;
        }
        log.info("Operation {} on organisation '{}' of realm '{}' done: {} member(s) processed, {} skipped, in {} ms",
                marker.get().type(), orgName, realm, counter.done, counter.skipped,
                Duration.ofNanos(System.nanoTime() - start).toMillis());
        return Result.DONE;
    }

    /**
     * The runner gave up after the last retry: under the lock, the failure is written on the marker, if it is still
     * the one of the operation.
     */
    public void recordFailure(String realm, String orgName, OrgOperationError error) {
        OrganizationRepresentation org = orgs.getByName(realm, orgName);
        if (PendingOperation.isPending(org)) {
            PendingOperation.fail(org, error, Instant.now().getEpochSecond());
            orgs.update(realm, org);
        }
    }

    /**
     * Keycloak 26 lets the members of a disabled organisation log in, with their roles: they are disabled one by one.
     * <p>
     * The org is marked disabled <b>before</b> its members are read: a member added at the same time is either read
     * here, or added after this read and then refused by OrgMemberServiceImpl.add, which checks the org again once the
     * user is a member (MemberEligibility.afterJoin). The request that recorded the operation already wrote
     * "enabled"; it is written again here if a console edit changed it (the marker is the target at the start of an
     * attempt).
     * <p>
     * No early return when the org is already disabled: an attempt that failed half way left members enabled, the next
     * one disables them. On a fully disabled org, the only enabled members left are the privileged ones.
     *
     * @return false if stopped
     */
    private boolean disable(String realm, String orgName, PendingOperation.Marker marker, Counter counter,
                            BooleanSupplier stopRequested) {
        OrganizationRepresentation org = orgs.getByName(realm, orgName);
        if (org.isEnabled()) {
            org.setEnabled(false);
            orgs.update(realm, org);
        }

        // the service accounts are members of the Keycloak organisation: they come through the same loop, the same
        // list and the same recovery as the people. One disabled by its admin is not listed and stays disabled when the
        // org is enabled again
        List<MemberRepresentation> toDisable = membersToDisable(realm, org);
        List<String> ids = toDisable.stream().map(MemberRepresentation::getId).toList();
        counter.total(ids.size());
        // recorded before they are disabled: after a failure half way, each user already disabled is listed and is
        // enabled again with the org. A listed user not disabled yet is simply enabled again, as it was
        addDisabledMembers(realm, orgName, ids);
        for (MemberRepresentation member : toDisable) {
            if (stopRequested.getAsBoolean()) {
                return false;
            }
            try {
                // a member suspended by the realm owner, already off: no write on enabled, the logout is harmless either way
                if (Boolean.TRUE.equals(member.isEnabled())) {
                    users.setEnabled(realm, member.getId(), false);
                }
                // the refresh tokens stop working; an access token already issued lives until it expires
                users.logout(realm, member.getId());
                counter.step();
            } catch (WebApplicationException e) {
                counter.skip(e, member.getId());
            }
        }

        // read again: the list may have changed (a listed member removed from the org meanwhile)
        OrganizationRepresentation current = orgs.getByName(realm, orgName);
        boolean changed = false;
        if (current.isEnabled()) {
            current.setEnabled(false);
            changed = true;
        }
        changed |= PendingOperation.clearIfSame(current, marker);
        if (changed) {
            orgs.update(realm, current);
        }
        return true;
    }

    /**
     * The members of the org to list and disable (its service accounts too): the enabled ones, plus those
     * suspended by the realm owner whose organisation's choice is still "enabled" (see AccountSuspensionService;
     * they are already disabled, only listed so a later lift restores them once the org is enabled again).
     * Privileged members are left out (see MemberEligibility): a privileged member cannot join an org through
     * Orgkeep, but may have been added before, in the console, or got its role afterwards, and disabling it could
     * lock the realm owner out. A member already disabled for another reason is left out, and stays disabled when
     * the org is enabled again.
     */
    private List<MemberRepresentation> membersToDisable(String realm, OrganizationRepresentation org) {
        List<MemberRepresentation> candidates = orgs.members(realm, org.getId()).stream()
                .filter(member -> Boolean.TRUE.equals(member.isEnabled()) || suspendedWithOrgChoiceEnabled(member))
                .toList();
        Set<String> privileged = eligibility.privilegedAmong(realm,
                candidates.stream().map(MemberRepresentation::getId).toList());

        List<MemberRepresentation> toDisable = new ArrayList<>();
        for (MemberRepresentation member : candidates) {
            if (privileged.contains(member.getId())) {
                log.warn("User {} is privileged: left enabled with the disabled organisation '{}' in realm '{}'",
                        member.getEmail(), org.getName(), realm);
                continue;
            }
            toDisable.add(member);
        }
        return toDisable;
    }

    private static boolean suspendedWithOrgChoiceEnabled(MemberRepresentation member) {
        return SuspensionAttributes.of(member)
                .map(found -> found.orgChoice() == SuspensionAttributes.OrgChoice.ENABLED)
                .orElse(false);
    }

    /**
     * The org is marked enabled <b>before</b> its members are enabled again: after a failure half way, some members
     * of an enabled org are still disabled, never the reverse (enabled members in a disabled org). The list of the
     * disabled members is kept until they are all enabled again: the next attempt finishes the job, even if the org is
     * already enabled.
     * <p>
     * The org is read again before the list is dropped. If it was disabled in the Keycloak console in the meantime,
     * the console wins: the members just enabled are disabled again (the disable steps run again, the marker is
     * cleared) and the org stays disabled.
     *
     * @return false if stopped
     */
    private boolean enable(String realm, String orgName, PendingOperation.Marker marker, Counter counter,
                           BooleanSupplier stopRequested) {
        OrganizationRepresentation org = orgs.getByName(realm, orgName);
        List<String> disabled = DisabledMembers.of(org);
        if (org.isEnabled() && disabled.isEmpty()) {
            counter.total(0);
            if (PendingOperation.clearIfSame(org, marker)) {
                orgs.update(realm, org);
            }
            return true;
        }
        if (!org.isEnabled()) {
            org.setEnabled(true);
            orgs.update(realm, org);
        }
        counter.total(disabled.size());

        for (String userId : disabled) {
            if (stopRequested.getAsBoolean()) {
                return false;
            }
            try {
                // a user deleted in the meantime is skipped; one suspended by the realm owner is not enabled (see
                // AccountSuspensionService): the id leaves the list like every other, and a later lift enables it only
                // if the org's choice is "enabled"
                Optional<UserRepresentation> user = users.find(realm, userId);
                if (user.isEmpty()) {
                    counter.skip(null, userId);
                    continue;
                }
                if (SuspensionAttributes.of(user.get()).isEmpty()) {
                    users.setEnabled(realm, userId, true);
                }
                counter.step();
            } catch (WebApplicationException e) {
                counter.skip(e, userId);
            }
        }

        OrganizationRepresentation current = orgs.getByName(realm, orgName);
        if (!current.isEnabled()) {
            log.warn("Organisation '{}' in realm '{}' was disabled again while it was being enabled: its members are "
                    + "disabled again", orgName, realm);
            // the disable steps count their own members: start the progress again, or done would exceed total
            counter.restart(OrgOperationType.DISABLING);
            return disable(realm, orgName, marker, counter, stopRequested);
        }
        boolean changed = DisabledMembers.remove(current, disabled);
        changed |= PendingOperation.clearIfSame(current, marker);
        if (changed) {
            orgs.update(realm, current);
        }
        return true;
    }

    /**
     * Adds these users to the list kept on the org, which may already list members disabled by an earlier attempt.
     * The org is read again rather than reused: the admin API replaces the whole representation, this keeps the
     * window where another write could be overwritten short.
     */
    private void addDisabledMembers(String realm, String orgName, List<String> userIds) {
        OrganizationRepresentation org = orgs.getByName(realm, orgName);
        if (DisabledMembers.add(org, userIds)) {
            orgs.update(realm, org);
        }
    }

    /** Counts the members processed, tells the progress, and logs every {@value #LOG_EVERY}. */
    private static final class Counter {
        private final Progress progress;
        private final String org;
        private final String realm;
        private OrgOperationType type;
        private int total;
        private int done;
        private int skipped;

        Counter(Progress progress, String org, String realm, OrgOperationType type) {
            this.progress = progress;
            this.org = org;
            this.realm = realm;
            this.type = type;
            log.info("Operation {} started on organisation '{}' of realm '{}'", type, org, realm);
        }

        void total(int total) {
            this.total = total;
            progress.total(total);
        }

        /** Forgets what was counted, for a second pass over the members in the same attempt. */
        void restart(OrgOperationType newType) {
            type = newType;
            done = 0;
            skipped = 0;
            total = 0;
            progress.restart();
        }

        void step() {
            done++;
            progress.step();
            if (done % LOG_EVERY == 0) {
                log.info("Operation {} on organisation '{}' of realm '{}': {}/{}", type, org, realm, done, total);
            }
        }

        /**
         * A member that no longer exists (404, or null when already known absent) is skipped, counted as done. Any other
         * error stops the attempt: an active member left in a disabled org would be an isolation hole.
         */
        void skip(WebApplicationException e, String userId) {
            if (e != null && e.getResponse().getStatus() != 404) {
                throw e;
            }
            log.warn("User {} no longer exists: skipped in operation {} on organisation '{}' of realm '{}'",
                    userId, type, org, realm);
            skipped++;
            step();
        }
    }
}
