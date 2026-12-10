package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * @param id   Keycloak user id
 * @param role highest role of the member in the organisation, as Orgkeep grants it: org-owner if the role is
 *             granted directly to the user, org-admin if the user is in the group /{org}/user-groups/admin,
 *             org-user otherwise
 * @param invitationPending true while the member (not an owner) still has the UPDATE_PASSWORD required action,
 *                          i.e. has not set a password through the invitation link or "forgot password"; the
 *                          invitation can then be sent again. Only in the members of an organisation: null in the
 *                          owners of the organisation lists and details
 * @param suspension        set by the realm owner only, null when the account is not suspended. suspendedBy is
 *                          null for an org admin (see SuspensionViews)
 * @param accountId         set by the realm owner only, null when none is set. Blanked for any other caller
 *                          (see SuspensionViews): the realm owner's reference for its customer's account
 */
public record OrgMember(
    String id,
    String username,
    @Schema(nullable = true) String email,
    @Schema(nullable = true) String firstName,
    @Schema(nullable = true) String lastName,
    @Schema(nullable = true) Boolean enabled,
    OrgRole role,
    @Schema(nullable = true) Boolean invitationPending,
    @Schema(nullable = true) Suspension suspension,
    @Schema(nullable = true) String accountId,
    @Schema(nullable = true) Boolean twoFactor){ }
