package org.orgkeep.api.model;

/** The realm-wide second factor setting: imposed on every organisation, present and future. */
public record TwoFactorRealmPolicy(boolean allOrganisations) { }
