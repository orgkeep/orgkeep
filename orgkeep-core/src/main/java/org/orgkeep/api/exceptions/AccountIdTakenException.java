package org.orgkeep.api.exceptions;

/**
 * The account id is already held by another user (409): a neutral message, never the holder (the realm owner's
 * reference for a customer account is not something to leak through a conflict on another one).
 */
public class AccountIdTakenException extends AlreadyExistsException {
    public AccountIdTakenException() {
        super("This account id is already in use");
    }
}
