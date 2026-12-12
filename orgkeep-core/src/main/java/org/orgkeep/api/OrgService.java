package org.orgkeep.api;

import org.orgkeep.api.model.CreateOrgRequest;
import org.orgkeep.api.model.CreateOrgResponse;
import org.orgkeep.api.model.OrgDetails;
import org.orgkeep.api.model.OrgStatus;
import org.orgkeep.api.model.OrgSummary;
import org.orgkeep.api.model.Page;

import java.util.List;

/**
 * Organisations are identified by their name: it is unique in a realm, never changes,
 * and is the key of the org client (org-{name}) and of the org groups (/{name}).
 */
public interface OrgService {
    /**
     * @throws org.orgkeep.api.exceptions.OrgAlreadyExistsException if an organisation has this name
     * @throws org.orgkeep.api.exceptions.MemberOfAnotherOrgException if the owner is a member of another organisation
     * @throws org.orgkeep.api.exceptions.PrivilegedUserException if the owner holds a realm role of Orgkeep or a role
     *         of the realm-management client
     * @throws org.orgkeep.api.exceptions.OperationNotAllowedException if the new organisation was disabled before its
     *         owner became a member: the creation is rolled back
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress on an organisation of this
     *         name or on the owner, after a short wait
     */
    CreateOrgResponse create(String realm,CreateOrgRequest request);

    /**
     * @param search     optional, matches organisation names (not exact)
     * @param catalog    optional, keeps the organisations with a product of this catalog
     * @param product    optional, keeps the organisations this product is assigned to (in any catalog, or in the one given).
     *                   An unknown catalog or product gives an empty list, like any filter that matches nothing
     * @param attributes optional, repeatable "key:value" pairs (AND); exclusive with search
     * @return the page, with the total number of organisations matching search, catalog, product and attributes
     *         (whatever first and max)
     * @throws org.orgkeep.api.exceptions.InvalidRequestException if an attribute pair is malformed, a key or value
     *         is invalid, the same key is given twice, or attributes is combined with search
     */
    Page<OrgSummary> list(String realm, String search, String catalog, String product, List<String> attributes,
                          int first, int max);

    /**
     * Names of the organisations matching the search, for a picker: one call, no total.
     *
     * @param search optional, matches organisation names (not exact)
     */
    List<String> names(String realm, String search, int max);

    /** @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name */
    OrgDetails get(String realm, String orgName);

    /**
     * The state of an organisation for its own admins: "enabled" (the target once an operation is recorded) and the
     * "operation", as on {@link #get}, without the rest of the details. A read: no lock.
     *
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name
     */
    OrgStatus status(String realm, String orgName);

    /**
     * Keycloak lets the members of a disabled organisation log in: disabling it also disables its enabled members
     * (and ends their sessions), except the privileged ones (a realm role of Orgkeep or a role of the realm-management
     * client); enabling it enables again only the members it disabled.
     * <p>
     * Returns once the operation is recorded on the organisation, not once it is done: a background job converges the
     * members (retried on failure, resumed after a restart). The returned details carry the target in "enabled" and the
     * "operation" to follow with {@link #get}; it is null once the job is done.
     *
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress on the organisation
     *         (single try, no wait), or an enable or disable is already queued or running on it
     */
    OrgDetails setEnabled(String realm, String orgName, boolean enabled);

    /**
     * @throws org.orgkeep.api.exceptions.OrgNotFoundException if no organisation has this name
     * @throws org.orgkeep.api.exceptions.ResourceBusyException if a change is in progress on the organisation
     *         (single try, no wait)
     */
    void delete(String realm, String orgName);
}
