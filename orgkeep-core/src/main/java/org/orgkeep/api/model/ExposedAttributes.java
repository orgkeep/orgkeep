package org.orgkeep.api.model;

import java.util.List;

/**
 * The integrator attribute keys exposed, realm-wide, in the tokens of every organisation's members and service
 * accounts (claim "org.<key>"), sorted. Backed by the protocol mappers of the "organization" client scope: the
 * mapper's existence is the source of truth, no list is kept elsewhere.
 */
public record ExposedAttributes(List<String> keys) { }
