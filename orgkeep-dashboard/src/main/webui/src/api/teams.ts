import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { deleteRequest, getJson, postJson, putJson, putRequest } from './http';
import { SERVICE_ACCOUNTS_KEY, TEAMS_KEY } from './queryKeys';
import { ORGANISATIONS_KEY } from './organisations';
import type { components } from './schema';

// The teams of an organisation, managed by its org admins (UserGroupsResource, TeamProductsResource,
// TeamCatalogRolesResource, AvailableProductsResource and AvailableCatalogsResource in orgkeep-core).
// A team is a user group of the org: it gives products of the org and catalog roles to its members.
// The records of org.orgkeep.api.model are aliases of the generated types (schema.d.ts, see `npm run api:generate`).
type Schemas = components['schemas'];

// A product given by a team. features: the features asked for by the org admin, null = every feature the org bought,
// also those it buys later. effectiveFeatures: what the members really get. quota: null = no quota of team, the
// members only use the pool of the org (always null for a metered product). featureQuotas (metered product): the
// quotas of team by metered feature, a feature missing there only uses the pool of the org
export type TeamProduct = Schemas['TeamProduct'];

export type TeamCatalogRole = Schemas['TeamCatalogRole'];

export type UserGroup = Schemas['UserGroup'];

// What a team manager sees of a person: enough to recognise them (TeamMember in the core)
export type TeamMember = Schemas['TeamMember'];

export type TeamMemberPage = Schemas['PageTeamMember'];

// A feature the org bought, as the org admin sees it
export type AvailableFeature = Schemas['AvailableFeature'];

// A product of the org, as the org admin sees it: the org admin cannot read the catalogs of the realm owner,
// the display names come with it
export type AvailableProduct = Schemas['AvailableProduct'];

// A catalog role the org admins can give through their teams (CatalogRole in the core)
export type GrantableRole = Schemas['CatalogRole'];

// features null: every feature the org bought. []: the product without any feature (refused for a metered product).
// quota null: no quota of team (always null for a metered product). cycle null: the cycle of the org.
// featureQuotas (metered product only): quotas of team by metered feature given (TeamFeatureQuota in the core),
// cycle null: the cycle of the org for the feature
export type GrantProductRequest = Schemas['GrantProductRequest'];

// Every query of this file starts with this key and the org: invalidating them refreshes the whole team screens

// encodeURIComponent: the names come from the URL, they must not be able to change the path of the call
function orgUrl(org: string): string {
  return `/api/organisations/${encodeURIComponent(org)}`;
}

function teamUrl(org: string, team: string): string {
  return `${orgUrl(org)}/user-groups/${encodeURIComponent(team)}`;
}

export function useUserGroups(org: string) {
  return useQuery({
    queryKey: [TEAMS_KEY, org, 'groups'],
    queryFn: () => getJson<UserGroup[]>(`${orgUrl(org)}/user-groups`),
  });
}

// The products of the org: what its teams can give
export function useAvailableProducts(org: string) {
  return useQuery({
    queryKey: [TEAMS_KEY, org, 'products'],
    queryFn: () => getJson<AvailableProduct[]>(`${orgUrl(org)}/products`),
  });
}

// The catalog roles the teams can give, in every catalog where the org has a product.
// One call for the catalogs, then one per catalog, all at once: Promise.all waits for all of them,
// like CompletableFuture.allOf.
async function fetchGrantableRoles(org: string): Promise<GrantableRole[]> {
  const catalogs = await getJson<string[]>(`${orgUrl(org)}/catalogs`);
  const perCatalog = await Promise.all(
    catalogs.map((catalog) => getJson<GrantableRole[]>(`${orgUrl(org)}/catalogs/${encodeURIComponent(catalog)}/roles`)),
  );
  return perCatalog.flat();
}

export function useGrantableRoles(org: string) {
  return useQuery({
    queryKey: [TEAMS_KEY, org, 'grantableRoles'],
    queryFn: () => fetchGrantableRoles(org),
  });
}

// After any change of a team: the list of the groups is read again (products, roles, members)
// (the service accounts list their teams too: their list is read again as well). A member added to or removed
// from a team also changes what ?team= of the org members endpoint returns (TeamPage.MembersSection): refresh it
// too, and a team deletion with it (useDeleteUserGroup calls this same function).
function useInvalidateTeams(org: string) {
  const queryClient = useQueryClient();
  return () => {
    void queryClient.invalidateQueries({ queryKey: [SERVICE_ACCOUNTS_KEY, org] });
    void queryClient.invalidateQueries({ queryKey: [ORGANISATIONS_KEY, 'detail', org, 'members'] });
    return queryClient.invalidateQueries({ queryKey: [TEAMS_KEY, org] });
  };
}

export function useCreateUserGroup(org: string) {
  const invalidate = useInvalidateTeams(org);
  return useMutation({
    mutationFn: (name: string) => postJson<UserGroup>(`${orgUrl(org)}/user-groups`, { name }),
    onSuccess: invalidate,
  });
}

export function useDeleteUserGroup(org: string) {
  const invalidate = useInvalidateTeams(org);
  return useMutation({
    mutationFn: (team: string) => deleteRequest(teamUrl(org, team)),
    onSuccess: invalidate,
  });
}

// PUT on the membership: putting a member twice in a team is not an error
export function useAddTeamMember(org: string, team: string) {
  const invalidate = useInvalidateTeams(org);
  return useMutation({
    mutationFn: (userId: string) => putRequest(`${teamUrl(org, team)}/members/${encodeURIComponent(userId)}`),
    onSuccess: invalidate,
  });
}

export function useRemoveTeamMember(org: string, team: string) {
  const invalidate = useInvalidateTeams(org);
  return useMutation({
    mutationFn: (userId: string) => deleteRequest(`${teamUrl(org, team)}/members/${encodeURIComponent(userId)}`),
    onSuccess: invalidate,
  });
}

// A service account of the org in the team, by name. Not in admin and users: the core answers 409
export function useAddTeamServiceAccount(org: string, team: string) {
  const invalidate = useInvalidateTeams(org);
  return useMutation({
    mutationFn: (name: string) => putRequest(`${teamUrl(org, team)}/service-accounts/${encodeURIComponent(name)}`),
    onSuccess: invalidate,
  });
}

export function useRemoveTeamServiceAccount(org: string, team: string) {
  const invalidate = useInvalidateTeams(org);
  return useMutation({
    mutationFn: (name: string) => deleteRequest(`${teamUrl(org, team)}/service-accounts/${encodeURIComponent(name)}`),
    onSuccess: invalidate,
  });
}

function teamProductUrl(org: string, team: string, catalog: string, product: string): string {
  return `${teamUrl(org, team)}/products/${encodeURIComponent(catalog)}/${encodeURIComponent(product)}`;
}

// Giving a product already given replaces what the team gives of it: the same call for "Give" and "Edit"
export function useGrantProduct(org: string, team: string) {
  const invalidate = useInvalidateTeams(org);
  return useMutation({
    mutationFn: ({ catalog, product, request }: { catalog: string; product: string; request: GrantProductRequest }) =>
      putJson<TeamProduct>(teamProductUrl(org, team, catalog, product), request),
    onSuccess: invalidate,
  });
}

export function useRevokeProduct(org: string, team: string) {
  const invalidate = useInvalidateTeams(org);
  return useMutation({
    mutationFn: ({ catalog, product }: { catalog: string; product: string }) =>
      deleteRequest(teamProductUrl(org, team, catalog, product)),
    onSuccess: invalidate,
  });
}

function teamRoleUrl(org: string, team: string, catalog: string, role: string): string {
  return `${teamUrl(org, team)}/catalogs/${encodeURIComponent(catalog)}/roles/${encodeURIComponent(role)}`;
}

export function useGrantCatalogRole(org: string, team: string) {
  const invalidate = useInvalidateTeams(org);
  return useMutation({
    mutationFn: ({ catalog, role }: { catalog: string; role: string }) =>
      putRequest(teamRoleUrl(org, team, catalog, role)),
    onSuccess: invalidate,
  });
}

export function useRevokeCatalogRole(org: string, team: string) {
  const invalidate = useInvalidateTeams(org);
  return useMutation({
    mutationFn: ({ catalog, role }: { catalog: string; role: string }) =>
      deleteRequest(teamRoleUrl(org, team, catalog, role)),
    onSuccess: invalidate,
  });
}

// The managers of a team, as people (GET .../managers, org admins and realm owner only): they need not be in the team
export function useTeamManagers(org: string, team: string) {
  return useQuery({
    queryKey: [TEAMS_KEY, org, 'managers', team],
    queryFn: () => getJson<TeamMember[]>(`${teamUrl(org, team)}/managers`),
  });
}

// Naming and removing the managers of a team: org admins, owners and the realm owner only (UserGroupsResource).
// Both calls are idempotent, and the core answers 409 on admin and users
export function useAddTeamManager(org: string, team: string) {
  const invalidate = useInvalidateTeams(org);
  return useMutation({
    mutationFn: (userId: string) => putRequest(`${teamUrl(org, team)}/managers/${encodeURIComponent(userId)}`),
    onSuccess: invalidate,
  });
}

export function useRemoveTeamManager(org: string, team: string) {
  const invalidate = useInvalidateTeams(org);
  return useMutation({
    mutationFn: (userId: string) => deleteRequest(`${teamUrl(org, team)}/managers/${encodeURIComponent(userId)}`),
    onSuccess: invalidate,
  });
}

// What a manager of a team may call (ManagedTeamResource in the core): read the team, list its members, search
// the members of the org who are not in it. Adding and removing a member use useAddTeamMember and
// useRemoveTeamMember above (same paths, the core allows the managers there). All of them are under [TEAMS_KEY, org],
// so every change of a team refreshes them.
export function useManagedTeam(org: string, team: string) {
  return useQuery({
    queryKey: [TEAMS_KEY, org, 'managed', team],
    queryFn: () => getJson<UserGroup>(teamUrl(org, team)),
  });
}

export function useManagedTeamMembers(org: string, team: string) {
  return useQuery({
    queryKey: [TEAMS_KEY, org, 'managed', team, 'members'],
    queryFn: () => getJson<TeamMember[]>(`${teamUrl(org, team)}/members`),
  });
}

// The search is required by the core (400 without it): the caller only enables the query for a non empty search
export function useTeamCandidates(org: string, team: string, search: string) {
  return useQuery({
    queryKey: [TEAMS_KEY, org, 'managed', team, 'candidates', search],
    queryFn: () => {
      const params = new URLSearchParams({ search, first: '0', max: '20' });
      return getJson<TeamMemberPage>(`${teamUrl(org, team)}/candidates?${params}`);
    },
    enabled: search !== '',
  });
}
