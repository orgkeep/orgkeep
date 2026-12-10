import { useMutation, useQueryClient } from '@tanstack/react-query';
import { deleteJson, getJson, putJson } from './http';
import { ORGANISATIONS_KEY, type OrgMember } from './organisations';
import { SERVICE_ACCOUNTS_KEY } from './queryKeys';
import type { ServiceAccount } from './serviceAccounts';
import type { components } from './schema';

// The account id endpoints of the API of the core (AccountIdsResource, AccountsResource in orgkeep-core): the
// realm owner's own reference for a member's or a service account's customer account, unique in the realm. Realm
// owner only: the core blanks accountId (null) for any other caller (see OrgMember / ServiceAccount).

type Schemas = components['schemas'];

// What an account id is found to hold (AccountLookup in the core). serviceAccount is the name of the service
// account, null for a person. organisation is never null: a holder in no organisation answers 404, like an
// unknown value.
export type AccountLookup = Schemas['AccountLookup'];

function memberAccountIdUrl(org: string, userId: string): string {
  return `/api/admin/organisations/${encodeURIComponent(org)}/members/${encodeURIComponent(userId)}/account-id`;
}

// After a member's account id changes: the members lists, which carry it, refresh
function useInvalidateMembers() {
  const queryClient = useQueryClient();
  return () => queryClient.invalidateQueries({ queryKey: [ORGANISATIONS_KEY] });
}

// Creates the account id or replaces it. Idempotent with the same value; a value already held by another user is a 409
export function useSetMemberAccountId(org: string) {
  const invalidate = useInvalidateMembers();
  return useMutation({
    mutationFn: ({ userId, accountId }: { userId: string; accountId: string }) =>
      putJson<OrgMember>(memberAccountIdUrl(org, userId), { accountId }),
    onSuccess: invalidate,
  });
}

// Idempotent: a member without one is unchanged
export function useRemoveMemberAccountId(org: string) {
  const invalidate = useInvalidateMembers();
  return useMutation({
    mutationFn: (userId: string) => deleteJson<OrgMember>(memberAccountIdUrl(org, userId)),
    onSuccess: invalidate,
  });
}

function serviceAccountAccountIdUrl(org: string, name: string): string {
  return `/api/admin/organisations/${encodeURIComponent(org)}/service-accounts/${encodeURIComponent(name)}/account-id`;
}

function useInvalidateServiceAccounts(org: string) {
  const queryClient = useQueryClient();
  return () => queryClient.invalidateQueries({ queryKey: [SERVICE_ACCOUNTS_KEY, org] });
}

export function useSetServiceAccountAccountId(org: string) {
  const invalidate = useInvalidateServiceAccounts(org);
  return useMutation({
    mutationFn: ({ name, accountId }: { name: string; accountId: string }) =>
      putJson<ServiceAccount>(serviceAccountAccountIdUrl(org, name), { accountId }),
    onSuccess: invalidate,
  });
}

export function useRemoveServiceAccountAccountId(org: string) {
  const invalidate = useInvalidateServiceAccounts(org);
  return useMutation({
    mutationFn: (name: string) => deleteJson<ServiceAccount>(serviceAccountAccountIdUrl(org, name)),
    onSuccess: invalidate,
  });
}

// Finds the holder of an account id (realm owner only): opens its organisation, or the page of the service
// account when it is one. Not a useQuery: it only runs when the realm owner asks for it (a button), and a 404 is
// an expected, shown answer rather than a failed background refetch.
export function useAccountLookup() {
  return useMutation({
    mutationFn: (accountId: string) => getJson<AccountLookup>(`/api/admin/accounts/${encodeURIComponent(accountId)}`),
  });
}
