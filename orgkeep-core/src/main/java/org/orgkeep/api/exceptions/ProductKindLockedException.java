package org.orgkeep.api.exceptions;

/**
 * The kind of a product (simple or metered) would change while it is assigned to organisations. Still a
 * {@link OperationNotAllowedException} (409), with a code in the body so that a client can offer the way out (a new
 * version of the product) without re-implementing the rule.
 */
public class ProductKindLockedException extends OperationNotAllowedException {
    /** The "code" of the error body. */
    public static final String CODE = "product-kind-locked";

    private final String product;

    public ProductKindLockedException(String product, String message) {
        super(message);
        this.product = product;
    }

    /** The product whose kind would change. */
    public String getProduct() {
        return product;
    }
}
