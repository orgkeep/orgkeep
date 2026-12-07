package org.orgkeep.api.model;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * @param secret the secret returned by the start call
 * @param code   a code the member's authenticator app shows for that secret
 * @param label  the name of the device in the member's account, "Authenticator" when absent
 */
public record ConfirmTotpRequest(
        @NotNull @Pattern(regexp = "[A-Za-z0-9]{20}") String secret,
        @NotNull @Pattern(regexp = "[0-9]{6,8}") String code,
        @Size(max = 255) String label) { }
