package org.orgkeep.components.organisation.realign;

import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import org.keycloak.representations.idm.RoleRepresentation;
import org.orgkeep.api.model.CatalogRoles;
import org.orgkeep.api.model.OrgGroups;
import org.orgkeep.api.model.OrgRole;
import org.orgkeep.api.model.RealignWarning;
import org.orgkeep.api.model.RealignWarningCode;
import org.orgkeep.api.model.TeamGrants;
import org.orgkeep.api.model.TwoFactor;
import org.orgkeep.components.catalog.product.ProductMapper;
import org.orgkeep.components.organisation.realign.OrgSnapshot.Assignment;
import org.orgkeep.components.organisation.realign.OrgSnapshot.CatalogGroup;
import org.orgkeep.components.organisation.realign.OrgSnapshot.CatalogInfo;
import org.orgkeep.components.organisation.realign.OrgSnapshot.GroupState;
import org.orgkeep.components.organisation.realign.OrgSnapshot.MappedRole;
import org.orgkeep.components.organisation.realign.OrgSnapshot.TeamState;
import org.orgkeep.components.organisation.realign.RealignPlan.GroupPlan;
import org.orgkeep.components.organisation.usergroup.team.TeamDerivation;
import org.orgkeep.components.organisation.usergroup.team.TeamMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Computes what a realign of an organisation changes, from a snapshot of it: a pure function, no Keycloak. For each
 * group, what it should carry (see below), then the difference with what it holds.
 * <ul>
 *   <li><b>a team</b> (any child of /{org}/user-groups): the roles and attributes of the products it gives, as
 *       {@link TeamDerivation} computes them (the same code as TeamAlignment), its choices normalised, the catalog
 *       roles it holds that an org admin may grant, and org-admin / org-user on admin / users. Nothing else;</li>
 *   <li><b>/{org}</b>: its two-factor roles as they are, nothing else. <b>/user-groups, /catalogs, /catalogs/{c},
 *       /service-accounts, /owners</b>: no role. <b>an assignment group</b>: its product role. Their attributes are never touched.</li>
 * </ul>
 * <b>Anything new written on a team or on a parent group must be added here</b>, or a realign will remove it.
 */
@ApplicationScoped
@RequiredArgsConstructor
public class RealignPlanner {
    private static final Set<String> TWO_FACTOR_ROLES = Set.of(TwoFactor.REQUIRED_ROLE, TwoFactor.ENFORCED_ROLE);

    private final TeamMapper teamMapper;
    private final ProductMapper productMapper;
    private final TeamDerivation derivation;

    public RealignPlan plan(OrgSnapshot snapshot) {
        List<GroupPlan> plans = new ArrayList<>();
        List<RealignWarning> warnings = new ArrayList<>();

        // the parents, in the order of the tree
        plans.add(parent(snapshot.root(), role -> role.clientId() == null && TWO_FACTOR_ROLES.contains(role.name())));
        if (snapshot.userGroups() != null) {
            plans.add(parent(snapshot.userGroups(), role -> false));
        }
        if (snapshot.catalogs() != null) {
            plans.add(parent(snapshot.catalogs(), role -> false));
        }
        // a catalog that cannot be read: its roles and derived attributes on the teams stay as they are, and it is said
        snapshot.unreadableCatalogs().stream().sorted().forEach(catalog -> warnings.add(
                new RealignWarning(OrgGroups.catalog(snapshot.org(), catalog), RealignWarningCode.CATALOG_UNREADABLE, null)));
        Map<String, Assignment> assigned = new TreeMap<>();
        snapshot.catalogGroups().stream().sorted(Comparator.comparing(CatalogGroup::catalog)).forEach(catalogGroup -> {
            plans.add(parent(catalogGroup.group(), role -> false));
            catalogGroup.assignments().stream()
                    .sorted(Comparator.comparing(assignment -> assignment.product().product()))
                    .forEach(assignment -> {
                        assigned.put(key(assignment.product().catalog(), assignment.product().product()), assignment);
                        plans.add(assignment(assignment, snapshot.catalogInfos().get(catalogGroup.catalog())));
                    });
        });

        // no role at all, as the teams' parents: a role mapped there reaches every service account or owner of the org
        if (snapshot.serviceAccounts() != null) {
            plans.add(parent(snapshot.serviceAccounts(), role -> false));
        }
        if (snapshot.owners() != null) {
            plans.add(parent(snapshot.owners(), role -> false));
        }

        snapshot.teams().stream().sorted(Comparator.comparing(team -> team.group().name())).forEach(team -> {
            plans.add(team(snapshot, team, assigned));
            team.subgroupPaths().stream().sorted()
                    .forEach(path -> warnings.add(new RealignWarning(path, RealignWarningCode.SUBGROUP, null)));
        });
        return new RealignPlan(plans.stream().filter(plan -> !plan.isEmpty()).toList(), warnings);
    }

    /** A parent group: only the roles accepted by {@code kept} stay, all the others go. */
    private GroupPlan parent(GroupState group, Predicate<MappedRole> kept) {
        List<MappedRole> revoke = group.roles().stream().filter(role -> !kept.test(role)).toList();
        return new GroupPlan(group.path(), group.id(), List.of(), revoke, null, List.of(), List.of());
    }

    /** An assignment group holds the role of its product, and nothing else. */
    private GroupPlan assignment(Assignment assignment, CatalogInfo info) {
        GroupState group = assignment.group();
        String catalog = assignment.product().catalog();
        String product = assignment.product().product();
        List<MappedRole> wanted = new ArrayList<>();
        // a role already mapped is kept (it exists, since Keycloak maps it); a missing one is restored if it exists
        group.roles().stream().filter(role -> catalog.equals(role.clientId()) && product.equals(role.name()))
                .forEach(wanted::add);
        if (wanted.isEmpty() && info != null) {
            role(info, product).filter(productMapper::isProduct)
                    .ifPresent(role -> wanted.add(MappedRole.ofClient(info.clientId(), info.clientUuid(), role)));
        }
        // the attributes of an assignment group are a source of truth: never written
        return roleDiff(group, wanted, null, List.of(), List.of());
    }

    private GroupPlan team(OrgSnapshot snapshot, TeamState team, Map<String, Assignment> assigned) {
        GroupState group = team.group();
        Map<String, List<String>> current = group.attributes() == null ? Map.of() : group.attributes();
        Map<String, List<String>> wanted = new HashMap<>();
        List<MappedRole> wantedRoles = new ArrayList<>();

        // the products the team gives, among the assigned ones: choices normalised, then what they derive
        assigned.values().stream()
                .filter(assignment -> teamMapper.gives(current, assignment.product().catalog(), assignment.product().product()))
                .forEach(assignment -> {
                    CatalogInfo info = snapshot.catalogInfos().get(assignment.product().catalog());
                    wanted.putAll(choices(current, assignment, info));
                    if (info == null) {
                        // unreadable catalog: nothing can be derived from it (what the team keeps is copied below)
                        return;
                    }
                    var shape = derivation.shape(info.roles(), assignment.product().product());
                    var derived = derivation.derive(assignment.product(), shape, group.name(), wanted);
                    wanted.putAll(derived.attributes());
                    derived.roles().forEach(name -> role(info, name)
                            .ifPresent(role -> wantedRoles.add(MappedRole.ofClient(info.clientId(), info.clientUuid(), role))));
                });

        // unreadable catalogs: the derived attributes stay as they are, whatever the team gives (its roles stay too)
        snapshot.unreadableCatalogs().forEach(catalog -> current.forEach((name, value) -> {
            if (name.startsWith(catalog + ".")) {
                wanted.put(name, value);
            }
        }));

        // the catalog roles the org admin chose, if still allowed
        for (MappedRole mapped : group.roles()) {
            CatalogInfo info = mapped.clientId() == null ? null : snapshot.catalogInfos().get(mapped.clientId());
            if (mapped.clientId() != null && snapshot.unreadableCatalogs().contains(mapped.clientId())) {
                wantedRoles.add(mapped);
            } else if (info != null && role(info, mapped.name()).filter(this::isAssignable).isPresent()) {
                wantedRoles.add(mapped);
            }
        }

        // org-admin on admin, org-user on users
        if (OrgGroups.isPredefined(group.name())) {
            OrgRole orgRole = OrgGroups.ADMIN_GROUP.equals(group.name()) ? OrgRole.ORG_ADMIN : OrgRole.ORG_USER;
            Optional.ofNullable(snapshot.orgRoles().get(orgRole.getRoleName())).ifPresent(wantedRoles::add);
        }

        List<String> written = wanted.keySet().stream()
                .filter(name -> !Objects.equals(current.get(name), wanted.get(name))).toList();
        List<String> removed = current.keySet().stream().filter(name -> !wanted.containsKey(name)).toList();
        boolean attributesChange = !written.isEmpty() || !removed.isEmpty();
        return roleDiff(group, wantedRoles, attributesChange ? wanted : null, written, removed);
    }

    /**
     * The choices of the team for an assigned product, as TeamMapper reads them: a value other than "listed" is "all",
     * the features that no longer exist are dropped from the list and from the quotas, a quota that is not a number goes
     * with its cycle, a cycle that is not a cycle goes alone. Only what Orgkeep writes is returned.
     *
     * @param info null if the catalog is unknown: nothing can be told about its features, all are kept
     */
    private Map<String, List<String>> choices(Map<String, List<String>> current, Assignment assignment, CatalogInfo info) {
        String catalog = assignment.product().catalog();
        String product = assignment.product().product();
        Predicate<String> stillExists = info == null ? feature -> true : features(info, product)::contains;
        Map<String, List<String>> choices = new HashMap<>();

        boolean listed = TeamGrants.LISTED_FEATURES.equals(CatalogRoles.firstValue(current, TeamGrants.product(catalog, product)));
        choices.put(TeamGrants.product(catalog, product), List.of(listed ? TeamGrants.LISTED_FEATURES : TeamGrants.ALL_FEATURES));
        if (listed) {
            // null when the product is not "listed": never here, but nothing guarantees it to the reader
            List<String> asked = Optional.ofNullable(teamMapper.askedFeatures(current, catalog, product)).orElse(List.of());
            List<String> features = asked.stream().filter(stillExists).toList();
            TeamMapper.putOrRemove(choices, TeamGrants.features(catalog, product), features);
        }

        Long quota = teamMapper.quota(current, catalog, product);
        if (quota != null) {
            choices.put(TeamGrants.quota(catalog, product), List.of(quota.toString()));
            var cycle = teamMapper.quotaCycle(current, catalog, product);
            if (cycle != null) {
                choices.put(TeamGrants.quotaCycle(catalog, product), List.of(cycle.getValue()));
            }
        }
        teamMapper.featureQuotas(current, catalog, product).forEach((feature, featureQuota) -> {
            if (!stillExists.test(feature)) {
                return;
            }
            choices.put(TeamGrants.featureQuota(catalog, product, feature), List.of(featureQuota.quota().toString()));
            if (featureQuota.cycle() != null) {
                choices.put(TeamGrants.featureQuotaCycle(catalog, product, feature), List.of(featureQuota.cycle().getValue()));
            }
        });
        return choices;
    }

    /** The names of the features of the product that exist in the catalog. */
    private Set<String> features(CatalogInfo info, String product) {
        return info.roles().stream().filter(role -> productMapper.isFeatureOf(role, product))
                .map(role -> productMapper.toFeature(product, role).name())
                .collect(Collectors.toSet());
    }

    /** The grants and revokes that bring the roles of the group to {@code wanted}. */
    private GroupPlan roleDiff(GroupState group, List<MappedRole> wanted, Map<String, List<String>> attributes,
                               List<String> written, List<String> removed) {
        List<MappedRole> grant = wanted.stream().distinct()
                .filter(role -> group.roles().stream().noneMatch(role::same)).toList();
        List<MappedRole> revoke = group.roles().stream()
                .filter(role -> wanted.stream().noneMatch(role::same)).toList();
        return new GroupPlan(group.path(), group.id(), grant, revoke, attributes, written, removed);
    }

    private static Optional<RoleRepresentation> role(CatalogInfo info, String name) {
        return info.roles().stream().filter(role -> name.equals(role.getName())).findFirst();
    }

    /** A catalog role (not a product or a feature) an org admin may give to a team. */
    private boolean isAssignable(RoleRepresentation role) {
        return CatalogRoles.TYPE_CATALOG_ROLE.equals(CatalogRoles.typeOf(role.getAttributes()))
                && Boolean.parseBoolean(CatalogRoles.firstValue(role.getAttributes(), CatalogRoles.ORG_GRANTABLE));
    }

    private static String key(String catalog, String product) {
        return catalog + "/" + product;
    }
}
