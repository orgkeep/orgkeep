package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * Something a realign saw and did not change.
 *
 * @param role set for {@link RealignWarningCode#ROLE_NOT_REMOVABLE} only
 */
public record RealignWarning(String path, RealignWarningCode code, @Schema(nullable = true) RoleRef role) { }
