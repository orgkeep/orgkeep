package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * The state of an organisation that its own admins may read: whether it is enabled and the enable or disable that is
 * running on it, if any.
 *
 * @param enabled   the target once an operation is recorded, as on OrgDetails
 * @param operation the enable or disable queued, running or stopped on a failure, null when there is none, as on
 *                  OrgDetails
 */
public record OrgStatus(
    boolean enabled,
    @Schema(nullable = true) OrgOperation operation){ }
