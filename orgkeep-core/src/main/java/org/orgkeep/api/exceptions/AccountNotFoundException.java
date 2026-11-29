package org.orgkeep.api.exceptions;

/**
 * No account holds this id (404): the same neutral message whether the value is simply unknown or held by a user
 * in no organisation (Orgkeep clears the value when a user leaves its org, so the latter is only reachable through
 * the console).
 */
public class AccountNotFoundException extends ResourceNotFoundException {
    public AccountNotFoundException() {
        super("No account holds this id");
    }
}
