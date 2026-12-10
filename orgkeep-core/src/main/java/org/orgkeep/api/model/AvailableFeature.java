package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * A feature an organisation bought, as its org admins see it to configure their teams.
 *
 * @param metered true if the org bought it with a quota
 * @param quota   quota of the org for a metered feature (its pool), null otherwise
 * @param cycle   its cycle, null otherwise
 * @param limit   the rule of the quota when it is full ({@code hard} or {@code soft}), null otherwise
 */
public record AvailableFeature(
    String name,
    @Schema(nullable = true) String displayName,
    boolean metered,
    @Schema(nullable = true) Long quota,
    @Schema(nullable = true) QuotaCycle cycle,
    @Schema(nullable = true) QuotaLimit limit){ }
