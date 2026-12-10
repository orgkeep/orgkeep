package org.orgkeep.web.openapi;

import org.orgkeep.api.model.OrgMember;
import org.orgkeep.api.model.OrgSummary;
import org.orgkeep.api.model.Page;

import java.util.List;

/**
 * Schemas of the paged lists, for the OpenAPI contract only. {@link Page} is generic and the contract cannot name a
 * type argument, so each page type an endpoint returns is described here by a plain record with the same shape.
 * Never instantiated: the endpoints really return {@code Page<T>}, serialised the same way.
 */
public final class PageSchemas {

    private PageSchemas() {
    }

    /** A page of {@link OrgSummary}. */
    public record OrgSummaryPage(List<OrgSummary> items, long total) { }

    /** A page of {@link OrgMember}. */
    public record OrgMemberPage(List<OrgMember> items, long total) { }
}
