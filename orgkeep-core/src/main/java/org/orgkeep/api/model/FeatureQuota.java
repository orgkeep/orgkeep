package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * What an organisation negotiated for a metered feature it bought: the pool of the org for this feature. Quota and
 * cycle are required, like the quota of a simple product: an org never gets unlimited access by mistake.
 *
 * @param limit the rule when the pool is full. Optional: null in a request means {@link QuotaLimit#HARD}. Always set
 *              in a response for an org quota, and always {@code HARD} for the quota of a team
 */
public record FeatureQuota(
    @NotNull
    @Positive
    Long quota,
    @NotNull
    QuotaCycle cycle,
    // always written in a response (a request without it reads HARD): required in the contract
    @Schema(required = true) QuotaLimit limit){

    /** A hard quota. */
    public FeatureQuota(Long quota, QuotaCycle cycle) {
        this(quota, cycle, QuotaLimit.HARD);
    }
}
