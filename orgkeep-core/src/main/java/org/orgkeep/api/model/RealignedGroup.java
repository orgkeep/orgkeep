package org.orgkeep.api.model;

import java.util.List;

/**
 * The changes of one group. Attributes are listed by name, never by value: a foreign attribute may hold anything.
 *
 * @param attributesWritten attributes added or whose value changes
 */
public record RealignedGroup(String path, List<RoleRef> rolesGranted, List<RoleRef> rolesRevoked,
                             List<String> attributesWritten, List<String> attributesRemoved) { }
