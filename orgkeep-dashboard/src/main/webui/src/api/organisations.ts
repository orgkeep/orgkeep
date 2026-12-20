import { useEffect, useRef } from 'react';
import { keepPreviousData, type QueryClient, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { deleteJson, deleteRequest, getJson, postJson, postRequest, putJson, putRequest } from './http';
import { SEATS_KEY, SERVICE_ACCOUNTS_KEY, TEAMS_KEY } from './queryKeys';
import type { components } from './schema';

// The organisations endpoints of the API of the core (OrganisationsResource, OrgProductsResource,
// OrgCatalogsResource and OrgAdminResource in orgkeep-core), called directly by the front.
// The types of the records of org.orgkeep.api.model are generated from the OpenAPI contract (schema.d.ts, see
// `npm run api:generate`): the exports below are aliases of them.
type Schemas = components['schemas'];

// An owner of an organisation is an OrgMember of the core
export type OrgOwner = Schemas['OrgMember'];

export type OrgSummary = Schemas['OrgSummary'];

// The paged lists of the core (Page<T>): the items of the page, and the total number of elements matching the request
// (search and filters applied), whatever the page. The contract names each page type (a generic cannot be described
// in it), so each page type is generated from its own schema of the contract.
export type OrgSummaryPage = Schemas['OrgSummaryPage'];
export type OrgMemberPage = Schemas['OrgMemberPage'];

// Lists are paged at 20: a page of the organisation list or of a member list.
export const PAGE_SIZE = 20;

// ownerEmail, ownerFirstName and ownerLastName are null when the organisation is created without an owner. With an
// owner, the names are required. maxMembers and maxServiceAccounts: null = no limit. The core refuses maxMembers=0
// with an ownerEmail: the owner takes a seat
export type CreateOrgRequest = Schemas['CreateOrgRequest'];

export type CreateOrgResponse = Schemas['CreateOrgResponse'];

// Every query of this file starts with this key: invalidating it refreshes all of them at once.
// Exported for teams.ts: adding or removing a member of a team must also refresh the member list of the org.
export const ORGANISATIONS_KEY = 'organisations';

// The organisations as the realm owner manages them
const ORGANISATIONS_URL = '/api/admin/organisations';

// Every filter is optional: '' means no filter. attributeKey and attributeValue go together: the core refuses
// "attribute" combined with "search" (400), so the front only sends it when search is empty (see OrganisationsPage)
export interface OrganisationFilters {
  search: string;
  // catalog and product: keeps the organisations this product of this catalog is assigned to
  catalog: string;
  product: string;
  // keeps the organisations with this integrator attribute set to this value
  attributeKey: string;
  attributeValue: string;
}

function fetchOrganisations(
  { search, catalog, product, attributeKey, attributeValue }: OrganisationFilters,
  page: number,
): Promise<OrgSummaryPage> {
  // URLSearchParams escapes the values, like @QueryParam on the Java side. Empty filters are left out.
  const params = new URLSearchParams();
  if (search) {
    params.set('search', search);
  }
  if (catalog) {
    params.set('catalog', catalog);
  }
  if (product) {
    params.set('product', product);
  }
  if (attributeKey && attributeValue) {
    params.set('attribute', `${attributeKey}:${attributeValue}`);
  }
  params.set('first', String((page - 1) * PAGE_SIZE));
  params.set('max', String(PAGE_SIZE));
  return getJson(`${ORGANISATIONS_URL}?${params}`);
}

export function useOrganisations(filters: OrganisationFilters, page: number) {
  return useQuery({
    // one cache entry per combination of filters and page: going back to a previous one shows its result at once
    // 'list' keeps these keys apart from those of one organisation below (['organisations', 'detail', org])
    queryKey: [
      ORGANISATIONS_KEY,
      'list',
      filters.search,
      filters.catalog,
      filters.product,
      filters.attributeKey,
      filters.attributeValue,
      page,
    ],
    queryFn: () => fetchOrganisations(filters, page),
    // while the result of a new search or page loads, keep showing the previous one instead of an empty table
    placeholderData: keepPreviousData,
    // a short delay between a change here (a mutation invalidates the list) and someone else's: not worth a
    // refetch on every focus of the window in between
    staleTime: 30_000,
    // refetch every 5 s while at least one row has a running job, so its badge goes away when it ends
    refetchInterval: (query) =>
      query.state.data?.items.some((org) => isRunning(org.operation)) ? LIST_POLL_MS : false,
  });
}

// Names only, for a picker (e.g. CatalogRolePage): one call, no total, the core's own default page size (20)
function fetchOrganisationNames(search: string): Promise<string[]> {
  const params = new URLSearchParams();
  if (search) {
    params.set('search', search);
  }
  return getJson(`/api/admin/organisation-names?${params}`);
}

export function useOrganisationNames(search: string) {
  return useQuery({
    queryKey: [ORGANISATIONS_KEY, 'names', search],
    queryFn: () => fetchOrganisationNames(search),
    placeholderData: keepPreviousData,
  });
}

// A query reads, a mutation writes. useMutation gives mutate() and the pending / error states of the call.
export function useCreateOrganisation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (request: CreateOrgRequest) => postJson<CreateOrgResponse>(ORGANISATIONS_URL, request),
    // the cached lists no longer match the server: mark them stale, TanStack Query fetches them again
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [ORGANISATIONS_KEY] }),
  });
}

// ---- Detail page of one organisation ----

export type OrgDetails = Schemas['OrgDetails'];

// The background job of an org that is being disabled or enabled (null on the org when there is none): type
// DISABLING | ENABLING, done / total members handled (null while queued or listing), failed + error when it stopped
export type OrgOperation = Schemas['OrgOperation'];

// Running = there is a job and it did not stop. A failed job stays on the org until a new enable / disable request.
export function isRunning(operation: OrgOperation | null | undefined): boolean {
  return operation != null && !operation.failed;
}

// Polling delays while a job runs: the detail page is watched closely, the list less so
const DETAIL_POLL_MS = 2000;
const LIST_POLL_MS = 5000;

// The enabled flag and the operation of an organisation, readable by its org admins (OrganisationStatusResource)
export type OrgStatus = Schemas['OrgStatus'];

// The org admins' path: the core opens it to the realm owner too. Under ORGANISATIONS_KEY, so the invalidations of the
// organisations refresh it; main.tsx invalidates [ORGANISATIONS_KEY, 'status'] on any 409 (a change refused because
// a job runs).
export function useOrgStatus(org: string) {
  return useQuery({
    queryKey: [ORGANISATIONS_KEY, 'status', org],
    queryFn: () => getJson<OrgStatus>(`/api/organisations/${encodeURIComponent(org)}/status`),
    // poll only while a job runs; otherwise read on mount and on window focus (the defaults)
    refetchInterval: (query) => (isRunning(query.state.data?.operation) ? DETAIL_POLL_MS : false),
  });
}

// What a job changes: the members (enabled state) and the service accounts of the org, and the lists of organisations
export function refreshAfterOperation(queryClient: QueryClient, org: string) {
  void queryClient.invalidateQueries({ queryKey: [ORGANISATIONS_KEY] });
  void queryClient.invalidateQueries({ queryKey: [SERVICE_ACCOUNTS_KEY, org] });
}

// For a page of an organisation: `locked` is true while its job runs, to disable the actions the core would refuse
// (409). While the status loads, or if it cannot be read, nothing is locked: the core still answers 409.
// Pass the `locked` flag to your own components as a prop; show `operation` with <OrgOperationNotice>.
export function useOrgLock(org: string) {
  const queryClient = useQueryClient();
  const operation = useOrgStatus(org).data?.operation ?? null;
  const locked = isRunning(operation);

  // When the job ends, refresh what it changed, once. The ref remembers whether the previous render had a running job
  // (like a field of a Java object that survives between calls).
  const wasLocked = useRef(locked);
  useEffect(() => {
    if (wasLocked.current && !locked) {
      refreshAfterOperation(queryClient, org);
    }
    wasLocked.current = locked;
  }, [locked, queryClient, org]);

  return { operation, locked };
}

// Values of the OrgRole enum of the core, as Jackson writes them
export type OrgRole = Schemas['OrgRole'];

// Set and lifted by the realm owner only (AccountSuspensionService in orgkeep-core). suspendedBy is the id of the
// realm owner who suspended the account; it is null for an org admin, who never sees who suspended. suspendedAt is
// null when the core could not parse the underlying attribute (set by a console edit rather than this code).
export type Suspension = Schemas['Suspension'];

// Blanked (null) accountId for any caller but the realm owner, including this member's own org admins and owners.
// invitationPending: true while the member has not chosen a password from the invitation email.
// twoFactor: null when the core did not read it
export type OrgMember = Schemas['OrgMember'];

// Values of the QuotaCycle enum of the core
export type QuotaCycle = Schemas['QuotaCycle'];

// Values of the QuotaLimit enum of the core: what the API does when the pool is full. HARD refuses the call (the
// default), SOFT lets it go through and records the overage (postpaid). In the tokens it is lowercase, and only
// written when soft
export type QuotaLimit = Schemas['QuotaLimit'];

// The quota of the org for a metered feature it bought (FeatureQuota in the core)
export type FeatureQuota = Schemas['FeatureQuota'];

// What the org negotiated for a product. Simple product: the quota of the org; quota, cycle and limit are null for a
// metered product (or a group changed outside of Orgkeep). Metered product: featureQuotas has the quota of the org
// for each metered feature bought, by feature name. The display name and the features are in the catalogs
// (api/products.ts)
export type OrgProduct = Schemas['OrgProduct'];

// The quotas depend on the kind of the product, checked by the core (400):
// - simple product: quota, cycle and limit, featureQuotas empty;
// - metered product: quota, cycle and limit null (the limit is per feature), one entry of featureQuotas per metered
//   feature bought.
export type AssignProductRequest = Schemas['AssignProductRequest'];

// encodeURIComponent: the name comes from the URL, it must not be able to change the path of the call
function orgUrl(org: string): string {
  return `${ORGANISATIONS_URL}/${encodeURIComponent(org)}`;
}

// The keys start with ORGANISATIONS_KEY: a change on an organisation refreshes the list too
// (owner, member count, product count), with a single invalidateQueries
export function useOrganisation(org: string) {
  return useQuery({
    queryKey: [ORGANISATIONS_KEY, 'detail', org],
    queryFn: () => getJson<OrgDetails>(orgUrl(org)),
    // refetch every 2 s while a job runs; false = stop polling (the function is called after each fetch)
    refetchInterval: (query) => (isRunning(query.state.data?.operation) ? DETAIL_POLL_MS : false),
  });
}

// The seats of one kind (members or service accounts): max null = no limit, used may exceed max when a limit
// was lowered (nobody is removed, only new additions are refused)
export type SeatCount = Schemas['SeatCount'];

export type Seats = Schemas['Seats'];

// A null value removes that limit
export type UpdateSeatsRequest = Schemas['UpdateSeatsRequest'];

// GET is open to any org admin of this org (org-owner included) and to the realm owner, so it uses the org
// admins' path (SeatsResource), unlike the admin-only PUT below (OrgSeatsResource)
function seatsUrl(org: string): string {
  return `/api/organisations/${encodeURIComponent(org)}/seats`;
}

export function useSeats(org: string) {
  return useQuery({
    queryKey: [SEATS_KEY, org],
    queryFn: () => getJson<Seats>(seatsUrl(org)),
  });
}

// Realm owner only. Replaces both limits at once; a null value removes that limit
export function useUpdateSeats(org: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (request: UpdateSeatsRequest) => putJson<Seats>(`/api/admin/organisations/${encodeURIComponent(org)}/seats`, request),
    onSuccess: (seats) => {
      // the response already has the new counts: no need to ask the server again for this query
      queryClient.setQueryData([SEATS_KEY, org], seats);
      // the org list ("12 / 20") and the detail page carry the limits too, but not the response of this call
      return queryClient.invalidateQueries({ queryKey: [ORGANISATIONS_KEY] });
    },
  });
}

// Every filter is optional: left out of the query means "no filter". page starts at 1 (like the organisation
// list); max overrides PAGE_SIZE for a picker that only needs a handful of names (e.g. 20 by default too);
// enabled lets a caller that mounts the hook ahead of time (e.g. a modal) skip the request until it is shown
export interface OrgMembersFilters {
  search?: string;
  team?: string;
  page?: number;
  max?: number;
  enabled?: boolean;
}

function fetchOrgMembers(org: string, { search, team, page = 1, max = PAGE_SIZE }: OrgMembersFilters): Promise<OrgMemberPage> {
  const params = new URLSearchParams();
  if (search) {
    params.set('search', search);
  }
  if (team) {
    params.set('team', team);
  }
  params.set('first', String((page - 1) * max));
  params.set('max', String(max));
  return getJson(`${membersUrl(org)}?${params}`);
}

export function useOrgMembers(org: string, filters: OrgMembersFilters = {}) {
  const { search, team, page = 1, max = PAGE_SIZE, enabled = true } = filters;
  return useQuery({
    // the path of the org admins (/api/organisations/{org}/members): the core opens it to the realm owner too
    queryKey: [ORGANISATIONS_KEY, 'detail', org, 'members', search, team, page, max],
    queryFn: () => fetchOrgMembers(org, filters),
    placeholderData: keepPreviousData,
    staleTime: 30_000,
    enabled,
  });
}

// firstName and lastName are required: Keycloak asks for them at login otherwise. An existing user keeps their own
export type AddMemberRequest = Schemas['AddMemberRequest'];

function membersUrl(org: string): string {
  return `/api/organisations/${encodeURIComponent(org)}/members`;
}

// After a member change: the members, the member count of the org, and the teams (every member is in "users")
function useInvalidateMembers(org: string) {
  const queryClient = useQueryClient();
  return () => {
    void queryClient.invalidateQueries({ queryKey: ['teams', org] });
    return queryClient.invalidateQueries({ queryKey: [ORGANISATIONS_KEY] });
  };
}

// Adding or removing a member changes the seats used: refresh that query too
function useInvalidateSeats(org: string) {
  const queryClient = useQueryClient();
  return () => queryClient.invalidateQueries({ queryKey: [SEATS_KEY, org] });
}

// The core creates the user if needed and sends the invitation email (choose a password)
export function useAddOrgMember(org: string) {
  const invalidate = useInvalidateMembers(org);
  const invalidateSeats = useInvalidateSeats(org);
  return useMutation({
    mutationFn: (request: AddMemberRequest) => postJson<OrgMember>(membersUrl(org), request),
    onSuccess: () => {
      void invalidate();
      void invalidateSeats();
    },
  });
}

// A new invitation email (expired link, SMTP configured later). Nothing changes in the member: no cache to refresh.
// The core answers 409 with its reason when nothing can be sent (no SMTP server, password already chosen)
export function useResendInvitation(org: string) {
  return useMutation({
    mutationFn: (userId: string) => postRequest(`${membersUrl(org)}/${encodeURIComponent(userId)}/invitation`),
  });
}

// The user is kept in Keycloak, only taken out of the org (and of its teams)
export function useRemoveOrgMember(org: string) {
  const invalidate = useInvalidateMembers(org);
  const invalidateSeats = useInvalidateSeats(org);
  return useMutation({
    mutationFn: (userId: string) => deleteRequest(`${membersUrl(org)}/${encodeURIComponent(userId)}`),
    onSuccess: () => {
      void invalidate();
      void invalidateSeats();
    },
  });
}

// Removes the second factor of a member (lost phone) and closes their sessions. The core refuses (409) oneself and,
// for an org admin, an owner: the message of the core is shown as it is.
export function useResetMemberTwoFactor(org: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (userId: string) => deleteRequest(`${membersUrl(org)}/${encodeURIComponent(userId)}/two-factor`),
    // the members lists show who has a second factor
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [ORGANISATIONS_KEY] }),
  });
}

// Disables or enables a member. Disabling also closes their sessions. The core refuses (409) oneself, an owner,
// a privileged account and an organisation that is disabled: the message of the core is shown as it is.
export function useSetMemberEnabled(org: string) {
  const invalidate = useInvalidateMembers(org);
  return useMutation({
    mutationFn: ({ userId, enabled }: { userId: string; enabled: boolean }) =>
      putJson<OrgMember>(`${membersUrl(org)}/${encodeURIComponent(userId)}/enabled`, { enabled }),
    onSuccess: invalidate,
  });
}

function suspensionUrl(org: string, userId: string): string {
  return `${orgUrl(org)}/members/${encodeURIComponent(userId)}/suspension`;
}

// Realm owner only. Disables the member and ends their sessions; suspending an already suspended member replaces
// the reason only (the date and the suspender are kept by the core).
export function useSuspendMember(org: string) {
  const invalidate = useInvalidateMembers(org);
  return useMutation({
    mutationFn: ({ userId, reason }: { userId: string; reason: string }) =>
      putJson<OrgMember>(suspensionUrl(org, userId), { reason }),
    onSuccess: invalidate,
  });
}

// Realm owner only. Enables the member again only if its organisation is enabled and its org admins had not
// separately disabled it; otherwise it stays disabled. Always 200, even when the member was not suspended.
export function useLiftMemberSuspension(org: string) {
  const invalidate = useInvalidateMembers(org);
  return useMutation({
    mutationFn: (userId: string) => deleteJson<OrgMember>(suspensionUrl(org, userId)),
    onSuccess: invalidate,
  });
}

function ownerUrl(org: string, userId: string): string {
  return `${orgUrl(org)}/owners/${encodeURIComponent(userId)}`;
}

// Ownership changes the owners shown on the organisation detail (header) and on the organisation list, and the
// role column of the members: all three are under ORGANISATIONS_KEY
function useInvalidateOwnership() {
  const queryClient = useQueryClient();
  return () => queryClient.invalidateQueries({ queryKey: [ORGANISATIONS_KEY] });
}

// Realm owner only. Grants ownership directly (not through a group) and takes the member out of "users" if they
// were in it. Idempotent: calling it again on an already-owner is a no-op, still answered 200. No request body.
export function useGrantOwnership(org: string) {
  const invalidate = useInvalidateOwnership();
  return useMutation({
    mutationFn: (userId: string) => putRequest(ownerUrl(org, userId)),
    onSuccess: invalidate,
  });
}

// Realm owner only. Revokes ownership: the former owner becomes a plain member again, joining "users" and
// keeping their teams. Idempotent: calling it on a member who is not an owner just makes sure they are in "users".
export function useRevokeOwnership(org: string) {
  const invalidate = useInvalidateOwnership();
  return useMutation({
    mutationFn: (userId: string) => deleteRequest(ownerUrl(org, userId)),
    onSuccess: invalidate,
  });
}

export function useOrgProducts(org: string) {
  return useQuery({
    queryKey: [ORGANISATIONS_KEY, 'detail', org, 'products'],
    queryFn: () => getJson<OrgProduct[]>(`${orgUrl(org)}/products`),
  });
}

// The claims the login client would put in the access token of a member, for an application asking for
// scope=openid plus these catalogs (realm owner only). Computed by Keycloak: a JSON object, never a signed token.
// Record<string, unknown>: the claims are only shown, the front does not read them.
// The token of a member and its introspection (TokenPreview in the core): claims only, never a signed token.
// Without lightweight tokens, both are the same claims.
export type TokenPreview = Schemas['TokenPreview'];

export function useTokenPreview(org: string, userId: string | null, catalogs: string[]) {
  return useQuery({
    // one cache entry per member and selection of catalogs: going back to a previous selection shows it at once
    queryKey: [ORGANISATIONS_KEY, 'detail', org, 'tokenPreview', userId, catalogs],
    queryFn: () => {
      // a repeated parameter (?catalog=prod&catalog=sandbox), read as a list by the core (@QueryParam List<String>)
      const params = new URLSearchParams();
      catalogs.forEach((catalog) => params.append('catalog', catalog));
      const query = params.size > 0 ? `?${params}` : '';
      return getJson<TokenPreview>(
        `${orgUrl(org)}/members/${encodeURIComponent(userId!)}/token-preview${query}`,
      );
    },
    // no call while no member is chosen (the modal is closed)
    enabled: userId !== null,
  });
}

export function useDeleteOrganisation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (org: string) => deleteRequest(orgUrl(org)),
    // removeQueries, not invalidate: the deleted org must not be fetched again (it would answer 404)
    onSuccess: (_result, org) => {
      queryClient.removeQueries({ queryKey: [ORGANISATIONS_KEY, 'detail', org] });
      return queryClient.invalidateQueries({ queryKey: [ORGANISATIONS_KEY] });
    },
  });
}

// Disabling also disables the members of the org (they can no longer log in), enabling enables them again.
// The core answers 202 with the org and its new job: the members are handled in the background. Sending the
// current value of `enabled` again is the retry of a stopped job.
export function useSetOrgEnabled(org: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (enabled: boolean) => putJson<OrgDetails>(`${orgUrl(org)}/enabled`, { enabled }),
    onSuccess: (details) => {
      // the response is the org with its job: show it at once, polling takes over from there
      queryClient.setQueryData([ORGANISATIONS_KEY, 'detail', org], details);
      // the list and the members of the org
      return queryClient.invalidateQueries({ queryKey: [ORGANISATIONS_KEY] });
    },
  });
}

// The URL of the assignment of a product of a catalog to the organisation
function assignmentUrl(org: string, catalog: string, product: string): string {
  return `${orgUrl(org)}/catalogs/${encodeURIComponent(catalog)}/products/${encodeURIComponent(product)}`;
}

// Assigning a product already assigned replaces what the org negotiated: the same call for "Assign" and "Edit"
export function useAssignProduct(org: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ catalog, product, request }: { catalog: string; product: string; request: AssignProductRequest }) =>
      putJson<OrgProduct>(assignmentUrl(org, catalog, product), request),
    // the product list counts its organisations (orgCount): refresh it too
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['products'] });
      // the core also changes the service accounts of the org (default catalogs) and the catalogs it offers
      void queryClient.invalidateQueries({ queryKey: [SERVICE_ACCOUNTS_KEY, org] });
      return queryClient.invalidateQueries({ queryKey: [ORGANISATIONS_KEY] });
    },
  });
}

export function useUnassignProduct(org: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ catalog, product }: { catalog: string; product: string }) =>
      deleteRequest(assignmentUrl(org, catalog, product)),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['products'] });
      // the core also changes the service accounts of the org (default catalogs) and the catalogs it offers
      void queryClient.invalidateQueries({ queryKey: [SERVICE_ACCOUNTS_KEY, org] });
      return queryClient.invalidateQueries({ queryKey: [ORGANISATIONS_KEY] });
    },
  });
}

export type RealignReport = Schemas['RealignReport'];
export type RealignedGroup = Schemas['RealignedGroup'];
export type RealignWarning = Schemas['RealignWarning'];
export type RoleRef = Schemas['RoleRef'];

// Realm owner only. Brings the teams of the org (and the groups above them) back to what Orgkeep writes. With
// dryRun=true nothing is written: the report shows what would change. The core answers 409 while another change of
// the org is in progress. The report lists names, never attribute values.
export function useRealignOrganisation(org: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ dryRun }: { dryRun: boolean }) =>
      postJson<RealignReport>(`${orgUrl(org)}/realign?dryRun=${dryRun}`, undefined),
    onSuccess: (_report, { dryRun }) => {
      if (dryRun) {
        return;
      }
      // an apply changes the teams, and what the token preview of the members shows (both under ORGANISATIONS_KEY)
      void queryClient.invalidateQueries({ queryKey: [TEAMS_KEY, org] });
      return queryClient.invalidateQueries({ queryKey: [ORGANISATIONS_KEY] });
    },
  });
}
