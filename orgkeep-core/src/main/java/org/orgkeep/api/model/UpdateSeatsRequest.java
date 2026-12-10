package org.orgkeep.api.model;

import jakarta.validation.constraints.PositiveOrZero;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * Replaces both seat limits of an organisation. A null value removes the corresponding limit (no limit).
 *
 * @param maxMembers         null = no limit, otherwise a non-negative integer; 0 freezes the organisation to its
 *                           current members
 * @param maxServiceAccounts null = no limit, otherwise a non-negative integer; 0 freezes the organisation to its
 *                           current service accounts
 */
public record UpdateSeatsRequest(
    @Schema(nullable = true) @PositiveOrZero Integer maxMembers,
    @Schema(nullable = true) @PositiveOrZero Integer maxServiceAccounts) { }
