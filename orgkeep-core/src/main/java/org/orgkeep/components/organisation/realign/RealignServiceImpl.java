package org.orgkeep.components.organisation.realign;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.RoleRepresentation;
import org.orgkeep.api.RealignService;
import org.orgkeep.api.exceptions.OrgNotFoundException;
import org.orgkeep.api.model.OrgGroups;
import org.orgkeep.api.model.RealignReport;
import org.orgkeep.api.model.RoleRef;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockMode;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.ResourceLocks;
import org.orgkeep.components.organisation.realign.OrgSnapshot.MappedRole;
import org.orgkeep.components.organisation.realign.RealignPlan.GroupPlan;
import org.orgkeep.repository.keycloak.KeycloakClients;
import org.orgkeep.repository.keycloak.KeycloakGroups;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import org.orgkeep.util.LogSafe;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Realigns an organisation: reads it, plans (RealignPlanner), then applies the plan. A dry run stops after the plan and
 * takes no lock, like every read. An applied realign holds ORG exclusive (a single try) from the snapshot to the last
 * write: no team is written meanwhile, and the snapshot is never one a dry run read earlier.
 * <p>
 * Every step converges, so the same call repeated finishes a realign that failed in the middle (Keycloak's admin API is
 * not transactional). For each group: grants first, so a team never loses a right it should keep, then revokes, then
 * the attributes in one write.
 */
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class RealignServiceImpl implements RealignService {
    /** Keycloak refuses to remove an admin role of this client that the caller does not hold. */
    private static final String REALM_MANAGEMENT = "realm-management";

    private final KeycloakOrgs orgs;
    private final KeycloakGroups groups;
    private final KeycloakClients clients;
    private final OrgSnapshotReader reader;
    private final RealignPlanner planner;
    private final ResourceLocks locks;

    @Override
    public RealignReport realign(String realm, String orgName, boolean dryRun) {
        orgs.getByName(realm, orgName);
        groups.findId(realm, OrgGroups.root(orgName)).orElseThrow(() -> new OrgNotFoundException(realm, orgName));
        if (dryRun) {
            RealignPlan plan = planner.plan(reader.read(realm, orgName));
            log.info("Realign dry run of organisation '{}' in realm '{}': {} group(s) would change",
                    LogSafe.of(orgName), LogSafe.of(realm), plan.groups().size());
            return plan.report(orgName, false);
        }
        // a heavy operation on the org: exclusive, a single immediate try, as ProductServiceImpl.assign
        try (HeldLocks ignored = locks.tryAcquire(LockRequest.org(realm, orgName, LockMode.EXCLUSIVE))) {
            RealignPlan plan = planner.plan(reader.read(realm, orgName));
            Map<String, Set<RoleRef>> refused = new HashMap<>();
            plan.groups().forEach(group -> apply(realm, group, refused));
            RealignReport report = plan.report(orgName, true, refused);
            log.info("Organisation '{}' realigned in realm '{}': {} group(s) changed, {} warning(s)",
                    LogSafe.of(orgName), LogSafe.of(realm), report.groups().size(), report.warnings().size());
            return report;
        }
    }

    private void apply(String realm, GroupPlan group, Map<String, Set<RoleRef>> refused) {
        grant(realm, group);
        revoke(realm, group, refused);
        if (group.attributes() != null) {
            groups.replaceAttributes(realm, group.id(), group.attributes());
        }
        // role and attribute names only, never values; the roles Keycloak refused are in the warning
        Set<RoleRef> notRemoved = refused.getOrDefault(group.path(), Set.of());
        List<MappedRole> revoked = group.revoke().stream().filter(role -> !notRemoved.contains(role.ref())).toList();
        log.info("Group '{}' realigned: granted {}, revoked {}, attributes written {}, removed {}",
                LogSafe.of(group.path()), refs(group.grant()), refs(revoked), safe(group.written()), safe(group.removed()));
    }

    /** Only client roles are ever granted: the realm roles of a group are kept or removed. */
    private void grant(String realm, GroupPlan group) {
        byClient(group.grant()).forEach((clientUuid, roles) ->
                clients.grantToGroup(realm, clientUuid, group.id(), representations(roles)));
    }

    private void revoke(String realm, GroupPlan group, Map<String, Set<RoleRef>> refused) {
        List<MappedRole> realmRoles = group.revoke().stream().filter(role -> role.clientId() == null).toList();
        revoke(group, realmRoles, false, refused, batch -> groups.removeRealmRoles(realm, group.id(), representations(batch)));
        byClient(group.revoke()).forEach((clientUuid, roles) -> revoke(group, roles,
                REALM_MANAGEMENT.equals(roles.get(0).clientId()), refused,
                batch -> clients.revokeFromGroup(realm, clientUuid, group.id(), representations(batch))));
    }

    /**
     * Removes the roles in one call, or one per call when {@code oneByOne} or when Keycloak refused the call (403): it
     * refuses an admin role the caller does not hold, and the whole call when it holds one of them. A refused role is
     * recorded in {@code refused} and must not block the others.
     */
    private void revoke(GroupPlan group, List<MappedRole> roles, boolean oneByOne, Map<String, Set<RoleRef>> refused,
                        Consumer<List<MappedRole>> remove) {
        if (roles.isEmpty()) {
            return;
        }
        if (!oneByOne) {
            try {
                remove.accept(roles);
                return;
            } catch (WebApplicationException e) {
                if (!isForbidden(e)) {
                    throw e;
                }
            }
        }
        for (MappedRole role : roles) {
            try {
                remove.accept(List.of(role));
            } catch (WebApplicationException e) {
                if (!isForbidden(e)) {
                    throw e;
                }
                refused.computeIfAbsent(group.path(), path -> new HashSet<>()).add(role.ref());
                String master = "an administrator of the master realm must remove it";
                if (role.clientId() == null) {
                    log.warn("Keycloak refused to remove the realm role '{}' from group '{}': {}",
                            LogSafe.of(role.name()), LogSafe.of(group.path()), master);
                } else {
                    log.warn("Keycloak refused to remove the role '{}' of client '{}' from group '{}': {}",
                            LogSafe.of(role.name()), LogSafe.of(role.clientId()), LogSafe.of(group.path()), master);
                }
            }
        }
    }

    private static boolean isForbidden(WebApplicationException e) {
        return e.getResponse().getStatus() == Response.Status.FORBIDDEN.getStatusCode();
    }

    private static Map<String, List<MappedRole>> byClient(List<MappedRole> roles) {
        Map<String, List<MappedRole>> byClient = new LinkedHashMap<>();
        roles.stream().filter(role -> role.clientUuid() != null)
                .forEach(role -> byClient.computeIfAbsent(role.clientUuid(), uuid -> new ArrayList<>()).add(role));
        return byClient;
    }

    private static List<RoleRepresentation> representations(List<MappedRole> roles) {
        return roles.stream().map(role -> {
            RoleRepresentation representation = new RoleRepresentation();
            representation.setId(role.id());
            representation.setName(role.name());
            return representation;
        }).toList();
    }

    private static List<String> refs(List<MappedRole> roles) {
        return roles.stream().map(role -> (role.clientId() == null ? "" : role.clientId() + "/") + role.name())
                .map(LogSafe::of).toList();
    }

    private static List<String> safe(List<String> names) {
        return names.stream().map(LogSafe::of).toList();
    }
}
