package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import java.util.List;

/**
 * A product assigned to an organisation, as its org admins see it to configure their teams: the org admins cannot read
 * the catalogs of the realm owner, the display names come with it.
 *
 * @param metered        true for a product with metered features: no quota of product, a quota per metered feature
 *                       (in {@code boughtFeatures}), and no quota of team
 * @param quota          simple product: quota of the org (its pool), the default cycle of a quota of team being
 *                       {@code cycle}. Null for a metered product
 * @param limit          the rule of the quota of the org when it is full: {@code hard} (refuse) or {@code soft}
 *                       (postpaid, the call goes through and the API records the overage). Null for a metered product.
 *                       Read only: the realm owner sets it, the pools of the teams are always hard
 * @param boughtFeatures features of the product the org bought, sorted by name: the most a team can give
 */
public record AvailableProduct(
    String catalog,
    String product,
    @Schema(nullable = true) String displayName,
    boolean metered,
    @Schema(nullable = true) Long quota,
    @Schema(nullable = true) QuotaCycle cycle,
    @Schema(nullable = true) QuotaLimit limit,
    List<AvailableFeature> boughtFeatures){ }
