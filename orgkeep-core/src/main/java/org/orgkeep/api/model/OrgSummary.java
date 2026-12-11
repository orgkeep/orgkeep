package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import java.util.List;
import java.util.Set;

/**
 * Light view of an organisation, as returned by the list endpoint: what a list screen shows on each row.
 *
 * @param id          Keycloak organisation id
 * @param owners      users holding the org-owner role directly, sorted by username. Empty if the org has no owner
 *                    yet, or no org client (created outside of Orgkeep)
 * @param memberCount people of the organisation, owners included (not its service accounts, which are members of the Keycloak organisation too)
 * @param products    products assigned to the org, as "catalog/product" (groups under /{org}/catalogs), sorted
 * @param maxMembers  maximum number of members, null = no limit; memberCount is the "used" of this limit
 * @param maxServiceAccounts maximum number of service accounts, null = no limit
 * @param operation  the enable or disable in progress (or stopped on a failure), null when there is none
 */
public record OrgSummary(
    String id,
    String name,
    Set<String> emailDomains,
    boolean enabled,
    List<OrgMember> owners,
    long memberCount,
    List<String> products,
    @Schema(nullable = true) Integer maxMembers,
    @Schema(nullable = true) Integer maxServiceAccounts,
    @Schema(nullable = true) OrgOperation operation){ }
