package org.orgkeep.components.organisation.realign;

import org.orgkeep.api.model.RealignReport;
import org.orgkeep.api.model.RealignWarning;
import org.orgkeep.api.model.RealignWarningCode;
import org.orgkeep.api.model.RealignedGroup;
import org.orgkeep.api.model.RoleRef;
import org.orgkeep.components.organisation.realign.OrgSnapshot.MappedRole;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a realign changes: the groups that differ from what Orgkeep writes, in the order of the report (the parents of
 * the org first, then the teams by name), and the warnings.
 */
public record RealignPlan(List<GroupPlan> groups, List<RealignWarning> warnings) {

    /** Client roles first by client (realm roles before), then by role. */
    static final Comparator<RoleRef> ROLE_ORDER = Comparator
            .comparing(RoleRef::client, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(RoleRef::role);

    private static final Comparator<MappedRole> MAPPED_ROLE_ORDER = Comparator.comparing(MappedRole::ref, ROLE_ORDER);

    /**
     * The changes of one group.
     *
     * @param attributes the whole map to write on the group, null if the attributes do not change
     * @param written    names of the attributes added or whose value changes
     * @param removed    names of the attributes removed
     */
    public record GroupPlan(String path, String id, List<MappedRole> grant, List<MappedRole> revoke,
                            Map<String, List<String>> attributes, List<String> written, List<String> removed) {
        public GroupPlan {
            grant = grant.stream().sorted(MAPPED_ROLE_ORDER).toList();
            revoke = revoke.stream().sorted(MAPPED_ROLE_ORDER).toList();
            written = written.stream().sorted().toList();
            removed = removed.stream().sorted().toList();
        }

        boolean isEmpty() {
            return grant.isEmpty() && revoke.isEmpty() && attributes == null;
        }
    }

    /** The report of the plan as it stands: a dry run, or an apply that was refused nothing. */
    public RealignReport report(String org, boolean applied) {
        return report(org, applied, Map.of());
    }

    /**
     * The report of an applied plan.
     *
     * @param refused by path of group, the roles Keycloak refused to remove: they are warnings, not revoked roles
     */
    public RealignReport report(String org, boolean applied, Map<String, Set<RoleRef>> refused) {
        List<RealignedGroup> reported = new ArrayList<>();
        List<RealignWarning> notRemovable = new ArrayList<>();
        for (GroupPlan group : groups) {
            Set<RoleRef> notRemoved = refused.getOrDefault(group.path(), Set.of());
            List<RoleRef> revoked = group.revoke().stream().map(MappedRole::ref)
                    .filter(role -> !notRemoved.contains(role)).toList();
            notRemoved.stream().sorted(ROLE_ORDER).forEach(role ->
                    notRemovable.add(new RealignWarning(group.path(), RealignWarningCode.ROLE_NOT_REMOVABLE, role)));
            List<RoleRef> granted = group.grant().stream().map(MappedRole::ref).toList();
            if (granted.isEmpty() && revoked.isEmpty() && group.written().isEmpty() && group.removed().isEmpty()) {
                continue;
            }
            reported.add(new RealignedGroup(group.path(), granted, revoked, group.written(), group.removed()));
        }
        List<RealignWarning> all = new ArrayList<>(warnings);
        all.addAll(notRemovable);
        return new RealignReport(org, applied, reported, all);
    }
}
