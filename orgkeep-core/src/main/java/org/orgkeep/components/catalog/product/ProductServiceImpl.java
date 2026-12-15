package org.orgkeep.components.catalog.product;

import org.orgkeep.api.ProductService;
import org.orgkeep.api.exceptions.FeatureNotFoundException;
import org.orgkeep.api.exceptions.InvalidRequestException;
import org.orgkeep.api.exceptions.OperationNotAllowedException;
import org.orgkeep.api.exceptions.ProductAlreadyAssignedException;
import org.orgkeep.api.exceptions.ProductKindLockedException;
import org.orgkeep.api.exceptions.ProductNotAssignedException;
import org.orgkeep.api.exceptions.ProductNotFoundException;
import org.orgkeep.api.exceptions.ResourceBusyException;
import org.orgkeep.api.exceptions.RoleNameTakenException;
import org.orgkeep.api.model.AssignProductRequest;
import org.orgkeep.api.model.Slug;
import org.orgkeep.api.model.CatalogRoles;
import org.orgkeep.api.model.CreateProductRequest;
import org.orgkeep.api.model.Feature;
import org.orgkeep.api.model.FeatureQuota;
import org.orgkeep.api.model.QuotaLimit;
import org.orgkeep.api.model.OrgGroups;
import org.orgkeep.api.model.OrgProduct;
import org.orgkeep.api.model.ParamDefinition;
import org.orgkeep.api.model.Product;
import org.orgkeep.api.model.UpdateFeatureRequest;
import org.orgkeep.api.model.UpdateProductRequest;
import org.orgkeep.components.catalog.CatalogSetup;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockMode;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.ResourceLocks;
import org.orgkeep.components.organisation.serviceaccount.ServiceAccounts;
import org.orgkeep.components.organisation.usergroup.team.TeamAlignment;
import org.orgkeep.components.organisation.usergroup.team.TeamCarryOver;
import org.orgkeep.components.organisation.usergroup.team.TeamClaims;
import org.orgkeep.repository.keycloak.KeycloakClientScopes;
import org.orgkeep.repository.keycloak.KeycloakClients;
import org.orgkeep.repository.keycloak.KeycloakGroups;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.GroupRepresentation;
import org.keycloak.representations.idm.OrganizationRepresentation;
import org.keycloak.representations.idm.ProtocolMapperRepresentation;
import org.keycloak.representations.idm.RoleRepresentation;
import org.orgkeep.util.LogSafe;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class ProductServiceImpl implements ProductService {
    /** Same rule as the names in the request records, for a role name read from the URL. */
    private static final Pattern SLUG = Pattern.compile(Slug.REGEXP);

    private final KeycloakClients clients;
    private final KeycloakClientScopes scopes;
    private final KeycloakGroups groups;
    private final KeycloakOrgs orgs;
    private final CatalogSetup catalogSetup;
    private final TeamAlignment teamAlignment;
    private final TeamCarryOver teamCarryOver;
    private final ProductMapper productMapper;
    private final ResourceLocks locks;
    private final ServiceAccounts serviceAccounts;

    @Override
    public Product create(String realm, String catalog, CreateProductRequest request) {
        ParamRules.checkSchema(request.params());
        Set<String> featureNames = new HashSet<>();
        request.features().forEach(feature -> {
            checkNotReserved(feature.name());
            if (!featureNames.add(feature.name())) {
                throw new InvalidRequestException("Feature '%s' is given twice".formatted(feature.name()));
            }
        });
        CatalogSetup.Ids ids = catalogSetup.get(realm, catalog);
        // checked before anything is created: only a product of this very catalog can be replaced
        if (request.replaces() != null && clients.findRole(realm, ids.clientUuid(), request.replaces())
                .filter(productMapper::isProduct).isEmpty()) {
            throw new InvalidRequestException("Product '%s' replaces '%s', which is not a product of the catalog '%s'"
                    .formatted(request.name(), request.replaces(), catalog));
        }

        RoleRepresentation product = productMapper.toRoleRepresentation(
                request.name(), request.displayName(), request.description(), request.params(), request.replaces());
        if (!clients.createRole(realm, ids.clientUuid(), product)) {
            throw new RoleNameTakenException(catalog, request.name());
        }
        try {
            List<String> created = new ArrayList<>(List.of(request.name()));
            for (Feature feature : request.features()) {
                RoleRepresentation representation = productMapper.toRoleRepresentation(request.name(), feature);
                clients.createRole(realm, ids.clientUuid(), representation);
                created.add(representation.getName());
            }
            // the requesting clients have fullScopeAllowed=false: a role only reaches a token through these mappings
            scopes.addClientRolesToScope(realm, ids.scopeId(), ids.clientUuid(), created);
            productMapper.toMappers(catalog, request.name())
                    .forEach(mapper -> scopes.addMapper(realm, ids.scopeId(), mapper));
            request.features().stream()
                    .filter(Feature::metered)
                    .forEach(feature -> scopes.addMapper(realm, ids.scopeId(),
                            productMapper.toFeatureMapper(catalog, request.name(), feature.name())));
        } catch (RuntimeException e) {
            // admin API calls are not transactional: a product without its features or mappers must not stay behind
            remove(realm, catalog, ids, request.name());
            throw e;
        }
        log.info("Product '{}' created in catalog '{}' of realm '{}'", LogSafe.of(request.name()), LogSafe.of(catalog),
                LogSafe.of(realm));
        return get(realm, catalog, request.name());
    }

    @Override
    public List<Product> list(String realm, String catalog) {
        CatalogSetup.Ids ids = catalogSetup.get(realm, catalog);
        // one call for every role of the catalog (attributes included), then one per product for its orgs
        List<RoleRepresentation> roles = clients.listRoles(realm, ids.clientUuid());
        return roles.stream()
                .filter(productMapper::isProduct)
                .sorted(Comparator.comparing(RoleRepresentation::getName))
                .map(product -> productMapper.toProduct(catalog, product, roles,
                        assignments(realm, catalog, ids.clientUuid(), product.getName()).size()))
                .toList();
    }

    @Override
    public Product get(String realm, String catalog, String product) {
        CatalogSetup.Ids ids = catalogSetup.get(realm, catalog);
        List<RoleRepresentation> roles = clients.listRoles(realm, ids.clientUuid());
        RoleRepresentation role = roles.stream()
                .filter(r -> product.equals(r.getName()) && productMapper.isProduct(r))
                .findFirst()
                .orElseThrow(() -> new ProductNotFoundException(catalog, product));
        return productMapper.toProduct(catalog, role, roles, assignments(realm, catalog, ids.clientUuid(), product).size());
    }

    @Override
    public Product update(String realm, String catalog, String product, UpdateProductRequest request) {
        ParamRules.checkSchema(request.params());
        CatalogSetup.Ids ids = catalogSetup.get(realm, catalog);
        RoleRepresentation current = getProductRole(realm, catalog, ids, product);

        // the values of the orgs follow the new schema: all checked before anything changes. Not reused by the
        // write loop below, under its own per-org lock, taken later: a renegotiation in between must not be missed
        Map<String, String> assignments = assignments(realm, catalog, ids.clientUuid(), product);
        assignments.forEach((org, path) -> groups.find(realm, path)
                .ifPresent(group -> withParams(org, attributes(group), request.params())));

        // Keycloak ignores a null field on update: an empty description removes the current one
        clients.updateRole(realm, ids.clientUuid(), product, productMapper.toRoleRepresentation(
                product, request.displayName(), request.description() == null ? "" : request.description(),
                request.params(), CatalogRoles.firstValue(current.getAttributes(), CatalogRoles.REPLACES)));
        // one organisation at a time, each under its own lock: a busy one is skipped, the others are done, and the
        // same call repeated finishes the job (the writes are idempotent). A 400 from withParams (values of an org
        // changed since the check above) stops the loop: the orgs already done keep the new schema, and the call
        // repeated after the org is fixed finishes the job, like for a 409
        List<String> busy = new ArrayList<>();
        assignments.forEach((org, path) -> {
            try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, org, LockMode.EXCLUSIVE))) {
                // read again under the lock: the values may have been renegotiated since the check above
                groups.find(realm, path).ifPresent(group -> {
                    groups.replaceAttributes(realm, group, withParams(org, attributes(group), request.params()));
                    // the teams carry a copy of the parameter values of their org
                    teamAlignment.align(realm, org, catalog, product);
                });
            } catch (ResourceBusyException e) {
                log.warn("Product '{}' of catalog '{}' not updated in organisation '{}' of realm '{}': a change is in progress",
                        LogSafe.of(product), LogSafe.of(catalog), LogSafe.of(org), LogSafe.of(realm));
                busy.add(org);
            }
        });
        if (!busy.isEmpty()) {
            throw ResourceBusyException.inSomeOrganisations();
        }
        log.info("Product '{}' of catalog '{}' updated in realm '{}'", LogSafe.of(product), LogSafe.of(catalog),
                LogSafe.of(realm));
        return get(realm, catalog, product);
    }

    @Override
    public void delete(String realm, String catalog, String product) {
        CatalogSetup.Ids ids = catalogSetup.get(realm, catalog);
        getProductRole(realm, catalog, ids, product);

        // the product role is granted to the assignment groups (and later to the teams): deleting it would silently
        // cut the access of these orgs, they must be unassigned first
        if (!clients.groupPathsWithRole(realm, ids.clientUuid(), product).isEmpty()) {
            throw new OperationNotAllowedException(
                    "Product '%s' is still assigned to organisations, unassign it first".formatted(product));
        }
        remove(realm, catalog, ids, product);
        log.info("Product '{}' deleted from catalog '{}' of realm '{}'", LogSafe.of(product), LogSafe.of(catalog),
                LogSafe.of(realm));
    }

    @Override
    public Product putFeature(String realm, String catalog, String product, String feature, UpdateFeatureRequest request) {
        if (!SLUG.matcher(feature).matches() || feature.length() > 50) {
            throw new InvalidRequestException("Feature name '%s': lowercase letters, digits and inner hyphens only".formatted(feature));
        }
        checkNotReserved(feature);
        CatalogSetup.Ids ids = catalogSetup.get(realm, catalog);
        getProductRole(realm, catalog, ids, product);

        String displayName = request == null ? null : request.displayName();
        String roleName = CatalogRoles.feature(product, feature);
        List<RoleRepresentation> roles = clients.listRoles(realm, ids.clientUuid());
        Optional<RoleRepresentation> existing = roles.stream()
                .filter(role -> roleName.equals(role.getName()))
                .findFirst();
        if (existing.isPresent()) {
            // metered is set at creation and kept: only the display name changes. Turning a bought feature into a
            // metered one would leave the orgs without a quota for it
            boolean metered = productMapper.toFeature(product, existing.get()).metered();
            if (request != null && request.metered() != null && request.metered() != metered) {
                throw new OperationNotAllowedException(
                        "Feature '%s' of the product '%s' is %s: this is set when a feature is created, delete and recreate it"
                                .formatted(feature, product, metered ? "metered" : "not metered"));
            }
            RoleRepresentation representation = productMapper.toRoleRepresentation(product,
                    new Feature(feature, displayName, metered));
            clients.updateRole(realm, ids.clientUuid(), representation.getName(), representation);
        } else {
            boolean metered = request != null && Boolean.TRUE.equals(request.metered());
            // the first metered feature changes the kind of the product: each org would go from a quota of product
            // to quotas per feature. Free while nobody has it, or if the product is already metered
            if (metered && !productMapper.isMetered(roles, product) && isAssigned(realm, catalog, ids, product)) {
                throw new ProductKindLockedException(product,
                        "Product '%s' is assigned to organisations and has no metered feature: a first one would change its quotas. Create a new product instead"
                                .formatted(product));
            }
            RoleRepresentation representation = productMapper.toRoleRepresentation(product,
                    new Feature(feature, displayName, metered));
            clients.createRole(realm, ids.clientUuid(), representation);
            scopes.addClientRolesToScope(realm, ids.scopeId(), ids.clientUuid(), List.of(representation.getName()));
            if (metered) {
                scopes.addMapper(realm, ids.scopeId(), productMapper.toFeatureMapper(catalog, product, feature));
            }
            log.info("Feature '{}' added to product '{}' of catalog '{}' in realm '{}'", LogSafe.of(feature),
                    LogSafe.of(product), LogSafe.of(catalog), LogSafe.of(realm));
        }
        return get(realm, catalog, product);
    }

    @Override
    public Product deleteFeature(String realm, String catalog, String product, String feature) {
        CatalogSetup.Ids ids = catalogSetup.get(realm, catalog);
        getProductRole(realm, catalog, ids, product);
        String roleName = CatalogRoles.feature(product, feature);
        List<RoleRepresentation> roles = clients.listRoles(realm, ids.clientUuid());
        RoleRepresentation role = roles.stream()
                .filter(r -> roleName.equals(r.getName()) && productMapper.isFeatureOf(r, product))
                .findFirst()
                .orElseThrow(() -> new FeatureNotFoundException(catalog, product, feature));
        Map<String, String> assignments = assignments(realm, catalog, ids.clientUuid(), product);
        boolean metered = productMapper.toFeature(product, role).metered();
        if (metered && !assignments.isEmpty()) {
            checkMeteredFeatureCanGo(realm, product, feature, roles, assignments);
        }

        // the orgs that bought it no longer have it, and their teams that listed it forget it. One organisation at a
        // time, each under its own lock: a busy one is skipped and the others are done. The role is deleted last and
        // only if no organisation was skipped, so that the same call repeated finishes the job (once the role is gone,
        // the call would answer 404 and the skipped organisations would keep a feature that no longer exists)
        List<String> busy = new ArrayList<>();
        assignments.forEach((org, path) -> {
            try (HeldLocks ignored = locks.acquire(LockRequest.org(realm, org, LockMode.EXCLUSIVE))) {
                groups.find(realm, path).ifPresent(group -> {
                    Map<String, List<String>> attributes = new HashMap<>(attributes(group));
                    List<String> bought = new ArrayList<>(attributes.getOrDefault(OrgGroups.BOUGHT_FEATURES_ATTRIBUTE, List.of()));
                    if (bought.remove(feature)) {
                        attributes.put(OrgGroups.BOUGHT_FEATURES_ATTRIBUTE, bought);
                        groups.replaceAttributes(realm, group, attributes);
                    }
                });
                teamAlignment.forgetFeature(realm, org, catalog, product, feature);
                // the role is deleted last: the teams of this org lose it now (aligned on the bought features, the
                // role mappings and the pools of the feature go), not only once every org has been done
                teamAlignment.align(realm, org, catalog, product);
            } catch (ResourceBusyException e) {
                log.warn("Feature '{}' of product '{}' in catalog '{}' not removed in organisation '{}' of realm '{}': "
                        + "a change is in progress", LogSafe.of(feature), LogSafe.of(product), LogSafe.of(catalog),
                        LogSafe.of(org), LogSafe.of(realm));
                busy.add(org);
            }
        });
        if (!busy.isEmpty()) {
            throw ResourceBusyException.inSomeOrganisations();
        }
        // Keycloak removes the role from the groups holding it: the teams lose it at once
        clients.deleteRole(realm, ids.clientUuid(), roleName);
        if (metered) {
            scopes.removeMappers(realm, ids.scopeId(),
                    List.of(productMapper.toFeatureMapper(catalog, product, feature).getName()));
        }
        log.info("Feature '{}' removed from product '{}' of catalog '{}' in realm '{}'", LogSafe.of(feature),
                LogSafe.of(product), LogSafe.of(catalog), LogSafe.of(realm));
        return get(realm, catalog, product);
    }

    @Override
    public OrgProduct assign(String realm, String orgName, String catalog, String product, AssignProductRequest request) {
        // a heavy operation on the org: exclusive, a single immediate try. No team of the org is written meanwhile,
        // and a change in progress on the org is answered with a 409 at once
        try (HeldLocks ignored = locks.tryAcquire(LockRequest.org(realm, orgName, LockMode.EXCLUSIVE))) {
            return assignLocked(realm, orgName, catalog, product, request);
        }
    }

    private OrgProduct assignLocked(String realm, String orgName, String catalog, String product,
                                    AssignProductRequest request) {
        orgs.getByName(realm, orgName);
        CatalogSetup.Ids ids = catalogSetup.get(realm, catalog);
        RoleRepresentation productRole = getProductRole(realm, catalog, ids, product);

        Map<String, Feature> features = new HashMap<>();
        clients.listRoles(realm, ids.clientUuid()).stream()
                .filter(role -> productMapper.isFeatureOf(role, product))
                .map(role -> productMapper.toFeature(product, role))
                .forEach(feature -> features.put(feature.name(), feature));
        List<String> unknown = request.boughtFeatures().stream().filter(feature -> !features.containsKey(feature)).toList();
        if (!unknown.isEmpty()) {
            throw new InvalidRequestException("Not features of the product '%s': %s".formatted(product, unknown));
        }
        checkQuotas(product, features.values(), request);
        List<ParamDefinition> schema = productMapper.params(productRole.getAttributes());
        Map<String, String> params = ParamRules.resolveValues(schema, request.params());
        // the values are copied on the teams as one JSON value, which must fit in a group attribute
        TeamClaims.checkParamsFit(schema, params);
        Map<String, List<String>> attributes = productMapper.toAssignmentAttributes(request, params);

        Optional<GroupRepresentation> existing = groups.find(realm, OrgGroups.assignment(orgName, catalog, product));
        String groupId;
        if (existing.isPresent()) {
            // already assigned: a new negotiation replaces the values. Read under the ORG exclusive lock held by
            // assign/assignLocked, with nothing writing the group in between: safe to write straight back on it
            GroupRepresentation group = existing.get();
            groupId = group.getId();
            groups.replaceAttributes(realm, group, attributes);
            log.info("Product '{}' of catalog '{}' renegotiated by organisation '{}' in realm '{}'",
                    LogSafe.of(product), LogSafe.of(catalog), LogSafe.of(orgName), LogSafe.of(realm));
            // idempotent, and what makes a repeated assign finish one that failed after the group was created
            serviceAccounts.makeCatalogAvailable(realm, orgName, catalog);
            recordAssignment(realm, orgName, catalog, product);
        } else {
            String catalogGroupId = catalogGroupId(realm, orgName, catalog);
            String assignmentPath = OrgGroups.assignment(orgName, catalog, product);
            // a name already taken here means the product was assigned since the check above
            groupId = groups.createChildIfAbsent(realm, assignmentPath, catalogGroupId, product, attributes)
                    .orElseThrow(() -> new ProductAlreadyAssignedException(orgName, catalog, product));
            try {
                clients.grantToGroup(realm, ids.clientUuid(), groupId, product);
            } catch (RuntimeException e) {
                // admin API calls are not transactional: a group without the product role must not stay behind
                groups.delete(realm, assignmentPath, groupId);
                throw e;
            }
            log.info("Product '{}' of catalog '{}' assigned to organisation '{}' in realm '{}'", LogSafe.of(product),
                    LogSafe.of(catalog), LogSafe.of(orgName), LogSafe.of(realm));
            carryOverTeams(realm, orgName, catalog, product, productRole, assignmentPath, groupId, request, params);
            // the service accounts of the org can now ask for the catalog (scope=<catalog>): the counterpart of what
            // unassign does with the last product of a catalog
            serviceAccounts.makeCatalogAvailable(realm, orgName, catalog);
            recordAssignment(realm, orgName, catalog, product);
            // a first assignment needs no alignment, except after the carry-over above (done there): a team can only
            // give a product already assigned, and unassign erases the choices of the teams
            return orgProduct(catalog, product, groupId, request, params);
        }
        // the teams giving the product follow what the org negotiated: quota, bought features, parameters
        teamAlignment.align(realm, orgName, catalog, product);
        return orgProduct(catalog, product, groupId, request, params);
    }

    /**
     * First assignment of a product that replaces another one the org has: the teams giving the replaced product
     * give this one too (see TeamCarryOver), then they are aligned on what the org negotiated. A failure rolls the
     * assignment back (teams revoked, group deleted), so that the same call repeated is a first assignment again and
     * copies again; without it, the group would be found and the call would take the renegotiation path.
     */
    private void carryOverTeams(String realm, String orgName, String catalog, String product, RoleRepresentation productRole,
                                String assignmentPath, String groupId, AssignProductRequest request,
                                Map<String, String> params) {
        String replaced = CatalogRoles.firstValue(productRole.getAttributes(), CatalogRoles.REPLACES);
        if (replaced == null) {
            return;
        }
        Optional<GroupRepresentation> replacedAssignment = groups.find(realm, OrgGroups.assignment(orgName, catalog, replaced));
        if (replacedAssignment.isEmpty()) {
            return;
        }
        try {
            // what the org bought is what was just written on the group: no need to read it back
            teamCarryOver.carryOver(realm, orgName, catalog, replaced, product,
                    orgProduct(catalog, product, groupId, request, params));
            teamAlignment.align(realm, orgName, catalog, product);
        } catch (RuntimeException e) {
            try {
                teamAlignment.revoke(realm, orgName, catalog, product);
                groups.delete(realm, assignmentPath, groupId);
                log.warn("Carry-over of the teams of organisation '{}' from '{}' to '{}' failed, assignment rolled back",
                        LogSafe.of(orgName), LogSafe.of(replaced), LogSafe.of(product));
            } catch (RuntimeException rollbackError) {
                log.error("Carry-over of the teams of organisation '{}' from '{}' to '{}' failed and the rollback failed too: "
                        + "the carry-over may be partial, finish it by hand (teams giving '{}', group '{}')",
                        LogSafe.of(orgName), LogSafe.of(replaced), LogSafe.of(product), LogSafe.of(product),
                        LogSafe.of(assignmentPath), rollbackError);
                e.addSuppressed(rollbackError);
            }
            throw e;
        }
    }

    /**
     * Adds "catalog/product" to the assigned-products attribute of the org, a display copy for the organisation
     * list (see AssignedProducts), once the group that grants the product is written. The org is read fresh
     * under the ORG exclusive lock assign already holds, to keep short the window where another instance could
     * overwrite it. A failure after the group is written leaves the attribute without the value: the same PUT
     * again finds the group already there and only adds the value (idempotent).
     */
    private void recordAssignment(String realm, String orgName, String catalog, String product) {
        OrganizationRepresentation org = orgs.getByName(realm, orgName);
        if (AssignedProducts.add(org, AssignedProducts.value(catalog, product))) {
            orgs.update(realm, org);
        }
    }

    private OrgProduct orgProduct(String catalog, String product, String groupId, AssignProductRequest request,
                                  Map<String, String> params) {
        // the rule is always set in the answer for a quota that exists: no rule asked means hard
        Map<String, FeatureQuota> featureQuotas = new TreeMap<>();
        request.featureQuotas().forEach((feature, quota) ->
                featureQuotas.put(feature, new FeatureQuota(quota.quota(), quota.cycle(), orHard(quota.limit()))));
        return new OrgProduct(catalog, product, groupId, request.quota(), request.cycle(),
                request.quota() == null ? null : orHard(request.limit()),
                request.boughtFeatures().stream().distinct().sorted().toList(), featureQuotas, params);
    }

    private static QuotaLimit orHard(QuotaLimit limit) {
        return limit == null ? QuotaLimit.HARD : limit;
    }

    /**
     * The quotas an assignment needs, after the kind of the product: a quota of product for a simple product, a quota
     * per metered feature bought for a metered one, and nothing else.
     *
     * @param features the features of the product
     * @throws InvalidRequestException naming what is missing or in excess
     */
    private static void checkQuotas(String product, Collection<Feature> features, AssignProductRequest request) {
        boolean metered = features.stream().anyMatch(Feature::metered);
        if (!metered) {
            if (request.quota() == null || request.cycle() == null) {
                throw new InvalidRequestException("Product '%s' needs a quota and its cycle".formatted(product));
            }
            if (!request.featureQuotas().isEmpty()) {
                throw new InvalidRequestException(
                        "Product '%s' has no metered feature: no quota per feature, only a quota of product".formatted(product));
            }
            return;
        }
        if (request.quota() != null || request.cycle() != null) {
            throw new InvalidRequestException(
                    "Product '%s' has metered features: no quota of product, a quota per metered feature bought".formatted(product));
        }
        if (request.limit() != null) {
            throw new InvalidRequestException(
                    "Product '%s' has metered features: no limit of product, the limit goes in each entry of featureQuotas"
                            .formatted(product));
        }
        // without an access role in the tokens, a product without any feature would give nothing
        if (request.boughtFeatures().isEmpty()) {
            throw new InvalidRequestException("Product '%s' has metered features: at least one feature must be bought".formatted(product));
        }
        Set<String> boughtMetered = new TreeSet<>();
        features.stream()
                .filter(feature -> feature.metered() && request.boughtFeatures().contains(feature.name()))
                .forEach(feature -> boughtMetered.add(feature.name()));
        List<String> missing = boughtMetered.stream()
                .filter(feature -> !request.featureQuotas().containsKey(feature))
                .toList();
        if (!missing.isEmpty()) {
            throw new InvalidRequestException(
                    "Metered features of the product '%s' bought without a quota: %s".formatted(product, missing));
        }
        List<String> extra = request.featureQuotas().keySet().stream()
                .filter(feature -> !boughtMetered.contains(feature))
                .sorted()
                .toList();
        if (!extra.isEmpty()) {
            throw new InvalidRequestException(
                    "Quotas for features of the product '%s' that are not metered features bought: %s".formatted(product, extra));
        }
    }

    @Override
    public void unassign(String realm, String orgName, String catalog, String product) {
        // a heavy operation on the org, like assign: exclusive, a single immediate try
        try (HeldLocks ignored = locks.tryAcquire(LockRequest.org(realm, orgName, LockMode.EXCLUSIVE))) {
            OrganizationRepresentation org = orgs.getByName(realm, orgName);
            String assignmentPath = OrgGroups.assignment(orgName, catalog, product);
            String groupId = groups.findId(realm, assignmentPath)
                    .orElseThrow(() -> new ProductNotAssignedException(orgName, catalog, product));

            // removed before the group: a failure after this leaves the group, the same DELETE again finds it
            // and finishes the job (idempotent)
            if (AssignedProducts.remove(org, AssignedProducts.value(catalog, product))) {
                orgs.update(realm, org);
            }
            groups.delete(realm, assignmentPath, groupId);
            // the teams no longer give it, and without any product in the catalog, no catalog role of it either
            teamAlignment.revoke(realm, orgName, catalog, product);
            if (!teamAlignment.hasAssignment(realm, orgName, catalog)) {
                teamAlignment.revokeCatalogRoles(realm, orgName, catalog);
                // and the service accounts of the org no longer have it by default (they could not ask it either)
                serviceAccounts.makeCatalogOptional(realm, orgName, catalog);
            }
            log.info("Product '{}' of catalog '{}' unassigned from organisation '{}' in realm '{}'",
                    LogSafe.of(product), LogSafe.of(catalog), LogSafe.of(orgName), LogSafe.of(realm));
        }
    }

    @Override
    public List<OrgProduct> listAssigned(String realm, String orgName) {
        orgs.getByName(realm, orgName);
        // one call for the catalogs of the org, then one per catalog for its products
        return groups.children(realm, catalogsGroupId(realm, orgName)).stream()
                .sorted(Comparator.comparing(GroupRepresentation::getName))
                .flatMap(catalogGroup -> groups.children(realm, catalogGroup.getId()).stream()
                        .sorted(Comparator.comparing(GroupRepresentation::getName))
                        .map(group -> productMapper.toOrgProduct(catalogGroup.getName(), group)))
                .toList();
    }

    /** The role of the product, checked to be a product (not a catalog role of the same client). */
    private RoleRepresentation getProductRole(String realm, String catalog, CatalogSetup.Ids ids, String product) {
        return clients.findRole(realm, ids.clientUuid(), product)
                .filter(productMapper::isProduct)
                .orElseThrow(() -> new ProductNotFoundException(catalog, product));
    }

    /**
     * A metered feature of an assigned product only goes if no org bought it (it carries a negotiated quota, removing it
     * would silently cut a capacity), and if it is not the last one (the kind of the product would change).
     *
     * @param roles       every role of the catalog client
     * @param assignments the orgs the product is assigned to, not empty
     */
    private void checkMeteredFeatureCanGo(String realm, String product, String feature, List<RoleRepresentation> roles,
                                          Map<String, String> assignments) {
        List<String> buyers = assignments.entrySet().stream()
                .filter(assignment -> groups.findId(realm, assignment.getValue())
                        .map(groupId -> groups.attributes(realm, groupId)
                                .getOrDefault(OrgGroups.BOUGHT_FEATURES_ATTRIBUTE, List.of())
                                .contains(feature))
                        .orElse(false))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
        if (!buyers.isEmpty()) {
            throw new OperationNotAllowedException(
                    "Metered feature '%s' of the product '%s' is bought by organisations, with a quota: %s"
                            .formatted(feature, product, buyers));
        }
        String roleName = CatalogRoles.feature(product, feature);
        boolean last = roles.stream()
                .filter(role -> productMapper.isFeatureOf(role, product) && !roleName.equals(role.getName()))
                .noneMatch(role -> productMapper.toFeature(product, role).metered());
        if (last) {
            throw new ProductKindLockedException(product,
                    "Feature '%s' is the last metered feature of the product '%s', which is assigned to organisations: without it, its quotas would change. Create a new product instead"
                            .formatted(feature, product));
        }
    }

    /**
     * @throws InvalidRequestException if the name of the feature is a key of the object of its product in the tokens
     */
    private static void checkNotReserved(String feature) {
        if (CatalogRoles.RESERVED_FEATURE_NAMES.contains(feature)) {
            throw new InvalidRequestException("Feature name '%s' is reserved, as are %s"
                    .formatted(feature, new TreeSet<>(CatalogRoles.RESERVED_FEATURE_NAMES)));
        }
    }

    private boolean isAssigned(String realm, String catalog, CatalogSetup.Ids ids, String product) {
        return !assignments(realm, catalog, ids.clientUuid(), product).isEmpty();
    }

    /** Org name → path of its assignment group, for the orgs the product is assigned to. */
    private Map<String, String> assignments(String realm, String catalog, String clientUuid, String product) {
        Map<String, String> assignments = new HashMap<>();
        for (String path : clients.groupPathsWithRole(realm, clientUuid, product)) {
            String org = OrgGroups.orgOfAssignment(path, catalog, product);
            if (org != null) {
                assignments.put(org, path);
            }
        }
        return assignments;
    }

    /**
     * The attributes of an assignment group with its parameter values fitted to a new schema: a removed parameter
     * goes, a new one gets its default.
     *
     * @throws InvalidRequestException naming the org if its values do not fit
     */
    private Map<String, List<String>> withParams(String org, Map<String, List<String>> attributes,
                                                 List<ParamDefinition> schema) {
        Set<String> names = new HashSet<>();
        schema.forEach(param -> names.add(param.name()));
        Map<String, String> kept = new HashMap<>(productMapper.paramValues(attributes));
        kept.keySet().retainAll(names);

        Map<String, String> resolved;
        try {
            resolved = ParamRules.resolveValues(schema, kept);
            TeamClaims.checkParamsFit(schema, resolved);
        } catch (InvalidRequestException e) {
            throw new InvalidRequestException("Organisation '%s': %s".formatted(org, e.getMessage()));
        }
        Map<String, List<String>> updated = new HashMap<>();
        attributes.forEach((attribute, values) -> {
            if (OrgGroups.paramOf(attribute) == null) {
                updated.put(attribute, values);
            }
        });
        resolved.forEach((name, value) -> updated.put(OrgGroups.paramAttribute(name), List.of(value)));
        return updated;
    }

    /** Deletes what exists of the product: its features, its mappers and those of its features, its role. */
    private void remove(String realm, String catalog, CatalogSetup.Ids ids, String product) {
        List<String> mappers = new ArrayList<>(productMapper.toMappers(catalog, product).stream()
                .map(ProtocolMapperRepresentation::getName)
                .toList());
        clients.listRoles(realm, ids.clientUuid()).stream()
                .filter(role -> productMapper.isFeatureOf(role, product))
                .forEach(role -> {
                    clients.deleteRole(realm, ids.clientUuid(), role.getName());
                    // a feature that is not metered has no mapper: its name is simply not found
                    String feature = productMapper.toFeature(product, role).name();
                    mappers.add(productMapper.toFeatureMapper(catalog, product, feature).getName());
                });
        scopes.removeMappers(realm, ids.scopeId(), mappers);
        if (clients.findRole(realm, ids.clientUuid(), product).isPresent()) {
            clients.deleteRole(realm, ids.clientUuid(), product);
        }
    }

    /**
     * The group of the catalogue in the org, created if missing. A name taken between the read and the create means
     * another call (console, another instance) created it: it is reused.
     */
    private String catalogGroupId(String realm, String orgName, String catalog) {
        String path = OrgGroups.catalog(orgName, catalog);
        Optional<String> existing = groups.findId(realm, path);
        if (existing.isPresent()) {
            return existing.get();
        }
        return groups.createChildIfAbsent(realm, path, catalogsGroupId(realm, orgName), catalog, Map.of())
                .or(() -> groups.findId(realm, path))
                // conflict, then gone again before the re-read: a 500 is acceptable for such an unlikely race
                .orElseThrow(() -> new IllegalStateException("Group %s is in conflict and not found".formatted(path)));
    }

    private String catalogsGroupId(String realm, String orgName) {
        // an org created outside of Orgkeep has no group tree
        return groups.findId(realm, OrgGroups.catalogs(orgName))
                .orElseThrow(() -> new OperationNotAllowedException(
                        "Organisation '%s' has no group %s: it was not created by Orgkeep"
                                .formatted(orgName, OrgGroups.catalogs(orgName))));
    }

    private static Map<String, List<String>> attributes(GroupRepresentation group) {
        return group.getAttributes() == null ? Map.of() : group.getAttributes();
    }
}
