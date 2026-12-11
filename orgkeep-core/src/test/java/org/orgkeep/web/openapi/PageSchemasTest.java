package org.orgkeep.web.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.orgkeep.api.model.OrgMember;
import org.orgkeep.api.model.OrgRole;
import org.orgkeep.api.model.OrgSummary;
import org.orgkeep.api.model.Page;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The page records of {@link PageSchemas} only describe the contract: the endpoints return {@code Page<T>}. This
 * guards the promise that both serialise to the same JSON.
 */
class PageSchemasTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private static OrgMember member() {
        return new OrgMember("u1", "alice", "alice@acme.org", "Alice", null, true, OrgRole.ORG_OWNER,
            null, null, null, false);
    }

    @Test
    void orgSummaryPageSerialisesLikePage() {
        List<OrgSummary> items = List.of(new OrgSummary("o1", "acme", Set.of("acme.org"), true,
            List.of(member()), 3, List.of("products/api"), 10, null, null));

        JsonNode expected = mapper.valueToTree(new Page<>(items, 42));
        JsonNode actual = mapper.valueToTree(new PageSchemas.OrgSummaryPage(items, 42));

        assertEquals(expected, actual);
    }

    @Test
    void orgMemberPageSerialisesLikePage() {
        List<OrgMember> items = List.of(member());

        JsonNode expected = mapper.valueToTree(new Page<>(items, 1));
        JsonNode actual = mapper.valueToTree(new PageSchemas.OrgMemberPage(items, 1));

        assertEquals(expected, actual);
    }
}
