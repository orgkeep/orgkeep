package org.orgkeep.components.organisation.attribute;

import org.orgkeep.api.exceptions.InvalidRequestException;
import org.orgkeep.api.model.OrgAttributes;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Parses the repeatable "attribute=key:value" query parameter of GET /admin/organisations (see
 * docs/design/organisations.md): each value split at the first ':'. 400 (InvalidRequestException) on a missing
 * ':', an empty side, an invalid key or value, or the same key given twice.
 */
public final class OrgAttributeFilter {
    private static final Pattern KEY = Pattern.compile(OrgAttributes.KEY_REGEXP);
    private static final Pattern VALUE = Pattern.compile(OrgAttributes.VALUE_REGEXP);

    private OrgAttributeFilter() {
    }

    /** @return the pairs, insertion order kept, as a map key -> value */
    public static Map<String, String> parse(List<String> attributes) {
        Map<String, String> pairs = new LinkedHashMap<>();
        for (String attribute : attributes) {
            int separator = attribute.indexOf(':');
            if (separator <= 0 || separator == attribute.length() - 1) {
                throw new InvalidRequestException(
                        "Invalid 'attribute' parameter '%s': expected 'key:value'".formatted(attribute));
            }
            String key = attribute.substring(0, separator);
            String value = attribute.substring(separator + 1);
            if (key.length() > OrgAttributes.MAX_KEY_LENGTH || !KEY.matcher(key).matches()) {
                throw new InvalidRequestException("Invalid attribute key '%s'".formatted(key));
            }
            if (value.length() > OrgAttributes.MAX_VALUE_LENGTH || !VALUE.matcher(value).matches()) {
                throw new InvalidRequestException("Invalid value for attribute '%s'".formatted(key));
            }
            if (pairs.put(key, value) != null) {
                throw new InvalidRequestException("Attribute key '%s' given more than once".formatted(key));
            }
        }
        return pairs;
    }

    /** Keycloak's q=: each pair as key:"value", joined by a space, always quoted (an unquoted space breaks the match). */
    public static String toQuery(Map<String, String> pairs) {
        return pairs.entrySet().stream()
                .map(entry -> entry.getKey() + ":\"" + entry.getValue() + "\"")
                .collect(Collectors.joining(" "));
    }
}
