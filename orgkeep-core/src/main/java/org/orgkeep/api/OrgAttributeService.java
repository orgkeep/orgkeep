package org.orgkeep.api;

import org.orgkeep.api.model.OrgAttribute;

import java.util.List;

/** Integrator attributes of an organisation: see docs/design/organisations.md. */
public interface OrgAttributeService {
    /** @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name */
    List<OrgAttribute> list(String realm, String orgName);

    /**
     * Exposed keys only, for an org admin (its own, or the realm owner).
     *
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name
     */
    List<OrgAttribute> listExposed(String realm, String orgName);

    /**
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name
     * @throws org.orgkeep.api.exceptions.AttributeLimitReachedException if the organisation already has
     *         org.orgkeep.api.model.OrgAttributes#MAX_PER_ORG distinct keys and this one is new
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress, after a short wait
     */
    OrgAttribute set(String realm, String orgName, String key, String value);

    /**
     * Idempotent: an absent key still repairs the mirror on /{org}.
     *
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress, after a short wait
     */
    void remove(String realm, String orgName, String key);
}
