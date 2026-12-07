package org.orgkeep.api.events;

/** Published on the Vert.x event bus when the realm owner turns the "all organisations" second factor setting on or off. */
public record TwoFactorAllOrganisationsChanged(String realm, boolean allOrganisations, String by) {
    public static final String ADDRESS = "orgkeep.two-factor-all-organisations-changed";
}
