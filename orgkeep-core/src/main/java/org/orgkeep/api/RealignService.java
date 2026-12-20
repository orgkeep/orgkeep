package org.orgkeep.api;

import org.orgkeep.api.model.RealignReport;

/**
 * Brings the teams of an organisation, and the groups above them, back to what Orgkeep writes: what the console or
 * any other tool changed by hand is removed or restored.
 */
public interface RealignService {
    /**
     * @param dryRun true: only computes the changes, takes no lock and writes nothing
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException     unknown organisation, or without its root group
     * @throws org.orgkeep.api.exceptions.ResourceBusyException    an applied realign while a change is in progress on the org
     */
    RealignReport realign(String realm, String orgName, boolean dryRun);
}
