import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { deleteJson, deleteRequest, getJson, postJson, putJson } from './http';
import { SEATS_KEY, SERVICE_ACCOUNTS_KEY, TEAMS_KEY } from './queryKeys';
import type { components } from './schema';

// The service accounts of an organisation, managed by its org admins and by the realm owner
// (ServiceAccountsResource in orgkeep-core). A service account is an application of the org that gets tokens
// with the client credentials grant. Its rights come from its teams, like a user.
// The records of org.orgkeep.api.model the contract describes are aliases of the generated types (schema.d.ts, see
// `npm run api:generate`); the other answers keep a hand-written type.
type Schemas = components['schemas'];

// name is a slug, unique in the org. clientId is what the application authenticates with, e.g. "org-acme.billing".
// userId is the id of the user behind the client: what a reserved catalog role is granted to. enabled false: no new
// token is issued. defaultCatalogs are the catalogs in every token, the others are asked with the scope parameter.
// teams are the names of the teams it belongs to. suspension: null when not suspended, set and lifted by the realm
// owner only. accountId: set by the realm owner only, null when none is set, blanked (null) for any other caller
export type ServiceAccount = Schemas['ServiceAccount'];

// What the application needs to get a token. The secret is only in the answers of the creation and of a rotation:
// the core never gives it again
export interface ServiceAccountCredentials {
  clientId: string;
  clientSecret: string;
  tokenUrl: string;
}

export interface ServiceAccountCreated {
  serviceAccount: ServiceAccount;
  credentials: ServiceAccountCredentials;
}

export type CreateServiceAccountRequest = Schemas['CreateServiceAccountRequest'];

// Replaces both values
export type UpdateServiceAccountRequest = Schemas['UpdateServiceAccountRequest'];

// The settings of one service account, for the realm owner only (ServiceAccountSettingsResource in orgkeep-core):
// the org admins never see them. lightweightTokens: the APIs receiving them must introspect them first
export type ServiceAccountSettings = Schemas['ServiceAccountSettings'];

// Every query of this file starts with this key and the org. The teams show the service accounts too
// (api/teams.ts invalidates this key when a team changes)

function orgUrl(org: string): string {
  return `/api/organisations/${encodeURIComponent(org)}`;
}

function serviceAccountsUrl(org: string): string {
  return `${orgUrl(org)}/service-accounts`;
}

function serviceAccountUrl(org: string, name: string): string {
  return `${serviceAccountsUrl(org)}/${encodeURIComponent(name)}`;
}

export function useServiceAccounts(org: string) {
  return useQuery({
    queryKey: [SERVICE_ACCOUNTS_KEY, org, 'list'],
    queryFn: () => getJson<ServiceAccount[]>(serviceAccountsUrl(org)),
  });
}

// One service account: the detail page of the realm owner
export function useServiceAccount(org: string, name: string) {
  return useQuery({
    queryKey: [SERVICE_ACCOUNTS_KEY, org, 'one', name],
    queryFn: () => getJson<ServiceAccount>(serviceAccountUrl(org, name)),
  });
}

// Realm owner only, under /api/admin: the same path as serviceAccountUrl, for the endpoints only it may call
function adminServiceAccountUrl(org: string, name: string): string {
  return `/api/admin/organisations/${encodeURIComponent(org)}/service-accounts/${encodeURIComponent(name)}`;
}

function settingsUrl(org: string, name: string): string {
  return `${adminServiceAccountUrl(org, name)}/settings`;
}

export function useServiceAccountSettings(org: string, name: string) {
  return useQuery({
    queryKey: [SERVICE_ACCOUNTS_KEY, org, 'settings', name],
    queryFn: () => getJson<ServiceAccountSettings>(settingsUrl(org, name)),
  });
}

export function useUpdateServiceAccountSettings(org: string, name: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (request: ServiceAccountSettings) => putJson<ServiceAccountSettings>(settingsUrl(org, name), request),
    // the answer is the mode as saved
    onSuccess: (saved) => queryClient.setQueryData([SERVICE_ACCOUNTS_KEY, org, 'settings', name], saved),
  });
}

// The catalogs where the org has a product: the only ones a service account can have by default (the core answers
// 400 otherwise). The same call as the team screens use for their roles.
export function useOrgCatalogs(org: string) {
  return useQuery({
    queryKey: [SERVICE_ACCOUNTS_KEY, org, 'catalogs'],
    queryFn: () => getJson<string[]>(`${orgUrl(org)}/catalogs`),
  });
}

// After a change: the list is read again. The teams too, they list their service accounts
function useInvalidate(org: string) {
  const queryClient = useQueryClient();
  return () => {
    void queryClient.invalidateQueries({ queryKey: [TEAMS_KEY, org] });
    return queryClient.invalidateQueries({ queryKey: [SERVICE_ACCOUNTS_KEY, org] });
  };
}

// Creating or deleting a service account changes the seats used: refresh that query too
function useInvalidateSeats(org: string) {
  const queryClient = useQueryClient();
  return () => queryClient.invalidateQueries({ queryKey: [SEATS_KEY, org] });
}

// The credentials come in the answer: the caller copies them into its own state to show them once (and resets this
// mutation), they are never put in the query cache
export function useCreateServiceAccount(org: string) {
  const invalidate = useInvalidate(org);
  const invalidateSeats = useInvalidateSeats(org);
  return useMutation({
    mutationFn: (request: CreateServiceAccountRequest) => postJson<ServiceAccountCreated>(serviceAccountsUrl(org), request),
    onSuccess: () => {
      void invalidate();
      void invalidateSeats();
    },
  });
}

export function useUpdateServiceAccount(org: string) {
  const invalidate = useInvalidate(org);
  return useMutation({
    mutationFn: ({ name, request }: { name: string; request: UpdateServiceAccountRequest }) =>
      putJson<ServiceAccount>(serviceAccountUrl(org, name), request),
    onSuccess: invalidate,
  });
}

// The old secret stops working at once. The new one is only in the answer: the caller shows it once, then resets this mutation
export function useRotateServiceAccountSecret(org: string) {
  return useMutation({
    mutationFn: (name: string) => postJson<ServiceAccountCredentials>(`${serviceAccountUrl(org, name)}/secret`, {}),
  });
}

export function useSetServiceAccountEnabled(org: string) {
  const invalidate = useInvalidate(org);
  return useMutation({
    mutationFn: ({ name, enabled }: { name: string; enabled: boolean }) =>
      putJson<ServiceAccount>(`${serviceAccountUrl(org, name)}/enabled`, { enabled }),
    onSuccess: invalidate,
  });
}

function suspensionUrl(org: string, name: string): string {
  return `${adminServiceAccountUrl(org, name)}/suspension`;
}

// Realm owner only. Disables the service account and ends its sessions; suspending an already suspended one
// replaces the reason only (the date and the suspender are kept by the core).
export function useSuspendServiceAccount(org: string) {
  const invalidate = useInvalidate(org);
  return useMutation({
    mutationFn: ({ name, reason }: { name: string; reason: string }) =>
      putJson<ServiceAccount>(suspensionUrl(org, name), { reason }),
    onSuccess: invalidate,
  });
}

// Realm owner only. Enables the service account again only if its organisation is enabled and its org admins had
// not separately disabled it; otherwise it stays disabled. Always 200, even when it was not suspended.
export function useLiftServiceAccountSuspension(org: string) {
  const invalidate = useInvalidate(org);
  return useMutation({
    mutationFn: (name: string) => deleteJson<ServiceAccount>(suspensionUrl(org, name)),
    onSuccess: invalidate,
  });
}

export function useDeleteServiceAccount(org: string) {
  const invalidate = useInvalidate(org);
  const invalidateSeats = useInvalidateSeats(org);
  return useMutation({
    mutationFn: (name: string) => deleteRequest(serviceAccountUrl(org, name)),
    onSuccess: () => {
      void invalidate();
      void invalidateSeats();
    },
  });
}
