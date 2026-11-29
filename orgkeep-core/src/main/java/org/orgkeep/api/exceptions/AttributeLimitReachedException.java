package org.orgkeep.api.exceptions;

/**
 * More integrator attributes than an organisation may have, or more exposed keys than the realm may have (409):
 * the caller already administers the resource it names.
 */
public class AttributeLimitReachedException extends OperationNotAllowedException {
    private AttributeLimitReachedException(String message) {
        super(message);
    }

    public static AttributeLimitReachedException perOrganisation(String orgName, int max) {
        return new AttributeLimitReachedException(
                "Organisation '%s' already has %d attributes, the maximum allowed".formatted(orgName, max));
    }

    public static AttributeLimitReachedException exposedKeys(int max) {
        return new AttributeLimitReachedException(
                "The realm already has %d exposed attribute keys, the maximum allowed".formatted(max));
    }
}
