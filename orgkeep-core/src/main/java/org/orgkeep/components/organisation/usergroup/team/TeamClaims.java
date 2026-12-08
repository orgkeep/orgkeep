package org.orgkeep.components.organisation.usergroup.team;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.orgkeep.api.exceptions.InvalidRequestException;
import org.orgkeep.api.model.ParamDefinition;
import org.orgkeep.api.model.ParamType;
import org.orgkeep.api.model.QuotaCycle;
import org.orgkeep.api.model.QuotaLimit;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The JSON values written on the groups of the teams, that the native mappers of a product put in the tokens as they
 * are: one value per quota pool ({@code <catalog>.<product>.quotas} for a simple product,
 * {@code <catalog>.<product>.<feature>.quotas} for a metered feature), one object for the parameters
 * ({@code <catalog>.<product>.params}).
 */
public final class TeamClaims {
    /** Keycloak stores a group attribute value in 255 characters. */
    public static final int MAX_VALUE_LENGTH = 255;

    private static final ObjectMapper JSON = new ObjectMapper();

    private TeamClaims() {
    }

    /**
     * One pool of a simple product or of a metered feature: {"pool":"/","quota":1000,"cycle":"monthly"}, or
     * {"pool":"/","quota":1000,"limit":"soft","cycle":"monthly"} for a soft one. The rule is only written when soft: a
     * pool without "limit" is hard. The API keys its counter by (org, catalog, product, feature, pool). Always built
     * the same way, fields in the same order: Keycloak only merges identical values, and the pool of the org is
     * carried by every team giving the product. Pool names are made of slugs, nothing to escape.
     */
    public static String pool(String pool, long quota, QuotaLimit limit, QuotaCycle cycle) {
        String rule = limit == QuotaLimit.SOFT ? ",\"limit\":\"" + QuotaLimit.SOFT.getValue() + "\"" : "";
        return "{\"pool\":\"%s\",\"quota\":%d%s,\"cycle\":\"%s\"}".formatted(pool, quota, rule, cycle.getValue());
    }

    /**
     * The parameter values of an org as a JSON object, typed after the schema ({"region":"eu","seats":10}), keys sorted
     * so that the value is stable. Null without any value: the token then has no "params".
     */
    public static String params(List<ParamDefinition> schema, Map<String, String> values) {
        if (values.isEmpty()) {
            return null;
        }
        Map<String, ParamType> types = new HashMap<>();
        schema.forEach(param -> types.put(param.name(), param.type()));

        ObjectNode node = JSON.createObjectNode();
        new TreeMap<>(values).forEach((name, value) -> {
            switch (types.getOrDefault(name, ParamType.STRING)) {
                case NUMBER -> putNumber(node, name, value);
                case BOOLEAN -> node.put(name, Boolean.parseBoolean(value));
                default -> node.put(name, value);
            }
        });
        return node.toString();
    }

    /**
     * @throws InvalidRequestException if the parameter values of an org would not fit in a group attribute
     */
    public static void checkParamsFit(List<ParamDefinition> schema, Map<String, String> values) {
        String params = params(schema, values);
        if (params != null && params.length() > MAX_VALUE_LENGTH) {
            throw new InvalidRequestException("The parameter values take %d characters in the token, %d at most: %s"
                    .formatted(params.length(), MAX_VALUE_LENGTH, params));
        }
    }

    private static void putNumber(ObjectNode node, String name, String value) {
        try {
            node.put(name, new BigDecimal(value));
        } catch (NumberFormatException e) {
            // checked by ParamRules when assigned: only a value changed outside of Orgkeep gets here, kept as text
            node.put(name, value);
        }
    }
}
