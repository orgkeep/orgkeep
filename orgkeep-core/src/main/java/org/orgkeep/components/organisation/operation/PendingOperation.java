package org.orgkeep.components.organisation.operation;

import org.keycloak.representations.idm.OrganizationRepresentation;
import org.orgkeep.api.model.OrgOperation;
import org.orgkeep.api.model.OrgOperationError;
import org.orgkeep.api.model.OrgOperationType;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The marker of an enable or disable that is queued, running or stopped, kept in attributes of the Keycloak
 * organisation: it is the durable queue, a restart or a failure resumes from it. All the names contain a "-", so they
 * are never integrator attributes (see organisations.md), never listed to an org admin and never in a token.
 * <p>
 * Like {@link org.orgkeep.components.organisation.member.DisabledMembers}, these methods only change the
 * representation: the caller saves it (KeycloakOrgs.update), under the ORG exclusive lock.
 */
public final class PendingOperation {
    public static final String ATTRIBUTE = "pending-operation";
    public static final String STARTED_AT = "pending-operation-started-at";
    public static final String FAILED_AT = "pending-operation-failed-at";
    public static final String ERROR = "pending-operation-error";

    private PendingOperation() {
    }

    /** What the job started with: it clears the marker only if it is still this one. */
    public record Marker(OrgOperationType type, long startedAt) {
    }

    /** The target of the operation; empty without marker, and for a value this code does not know. */
    public static Optional<OrgOperationType> type(OrganizationRepresentation org) {
        String value = first(org, ATTRIBUTE);
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(OrgOperationType.valueOf(value.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** True when the marker holds a value this code does not know (a console edit). */
    public static boolean unknown(OrganizationRepresentation org) {
        return first(org, ATTRIBUTE) != null && type(org).isEmpty();
    }

    public static boolean isFailed(OrganizationRepresentation org) {
        return first(org, FAILED_AT) != null;
    }

    /** Queued or running: a marker that has not been given up on. */
    public static boolean isPending(OrganizationRepresentation org) {
        return type(org).isPresent() && !isFailed(org);
    }

    public static Optional<Marker> marker(OrganizationRepresentation org) {
        return type(org).map(type -> new Marker(type, number(org, STARTED_AT, 0)));
    }

    /** Records an operation: any earlier failure is forgotten. */
    public static void start(OrganizationRepresentation org, OrgOperationType type, long now) {
        attributes(org).put(ATTRIBUTE, List.of(type.name().toLowerCase(Locale.ROOT)));
        attributes(org).put(STARTED_AT, List.of(Long.toString(now)));
        attributes(org).remove(FAILED_AT);
        attributes(org).remove(ERROR);
    }

    /** A failed marker taken up again: same operation, new start. */
    public static void restart(OrganizationRepresentation org, long now) {
        attributes(org).put(STARTED_AT, List.of(Long.toString(now)));
        attributes(org).remove(FAILED_AT);
        attributes(org).remove(ERROR);
    }

    public static void fail(OrganizationRepresentation org, OrgOperationError error, long now) {
        attributes(org).put(FAILED_AT, List.of(Long.toString(now)));
        attributes(org).put(ERROR, List.of(error.name()));
    }

    /** @return true if the representation changed */
    public static boolean clear(OrganizationRepresentation org) {
        if (org.getAttributes() == null) {
            return false;
        }
        boolean changed = false;
        for (String name : List.of(ATTRIBUTE, STARTED_AT, FAILED_AT, ERROR)) {
            changed |= org.getAttributes().remove(name) != null;
        }
        return changed;
    }

    /** Clears the marker only if it is still the one the job started with (a new operation keeps its own). */
    public static boolean clearIfSame(OrganizationRepresentation org, Marker marker) {
        return marker(org).filter(marker::equals).isPresent() && clear(org);
    }

    /** The view of the API, null without marker. Progress comes from memory (null when this instance does not run it). */
    public static OrgOperation toApi(OrganizationRepresentation org, OrgOperations.Counts counts) {
        Optional<OrgOperationType> type = type(org);
        if (type.isEmpty()) {
            return null;
        }
        boolean failed = isFailed(org);
        Long failedAt = failed ? number(org, FAILED_AT, 0) : null;
        OrgOperationError error = failed ? error(org) : null;
        return new OrgOperation(type.get(), number(org, STARTED_AT, 0),
                counts == null ? null : counts.done(), counts == null ? null : counts.total(),
                failed, failedAt, error);
    }

    // a value unknown to the code (console edit) reads as UNEXPECTED
    private static OrgOperationError error(OrganizationRepresentation org) {
        String value = first(org, ERROR);
        if (value == null) {
            return OrgOperationError.UNEXPECTED;
        }
        try {
            return OrgOperationError.valueOf(value);
        } catch (IllegalArgumentException e) {
            return OrgOperationError.UNEXPECTED;
        }
    }

    private static long number(OrganizationRepresentation org, String name, long fallback) {
        String value = first(org, name);
        if (value == null) {
            return fallback;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String first(OrganizationRepresentation org, String name) {
        if (org.getAttributes() == null) {
            return null;
        }
        List<String> values = org.getAttributes().get(name);
        return values == null || values.isEmpty() ? null : values.getFirst();
    }

    private static java.util.Map<String, List<String>> attributes(OrganizationRepresentation org) {
        if (org.getAttributes() == null) {
            org.setAttributes(new HashMap<>());
        }
        return org.getAttributes();
    }
}
