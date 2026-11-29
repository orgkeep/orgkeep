package org.orgkeep.api.model;

/**
 * One integrator attribute of an organisation.
 *
 * @param exposed whether this key goes into the tokens of the organisation's members and service accounts (claim
 *                "org.<key>"): always true in what AttributesResource returns to an org admin, which only ever
 *                sees exposed keys
 */
public record OrgAttribute(String key, String value, boolean exposed) { }
