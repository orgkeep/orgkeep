package org.orgkeep.api.model;

import java.util.List;

/**
 * What a realign of an organisation changes (dry run) or changed (applied): its groups that differ from what Orgkeep
 * writes, and what it saw but never changes.
 *
 * @param applied false for a dry run: nothing was written
 * @param groups  only the groups with at least one change, the parents of the org first, then the teams by name
 */
public record RealignReport(String organisation, boolean applied, List<RealignedGroup> groups,
                            List<RealignWarning> warnings) { }
