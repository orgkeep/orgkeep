import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { getJson, putJson } from './http';
import type { components } from './schema';

// The second factor required by an organisation (TwoFactorPolicyResource, TwoFactorEnforcementResource and
// TwoFactorRealmResource in orgkeep-core). The types of the records of org.orgkeep.api.model are aliases of the
// generated ones (schema.d.ts, see `npm run api:generate`).
type Schemas = components['schemas'];

// The policy of one organisation. required: the effective policy, members must have a second factor. enforced:
// imposed by the realm owner, an org admin cannot turn it off. allOrganisations: the realm owner imposes it on every
// organisation, "enforced" cannot be turned off for one org
export type TwoFactorPolicy = Schemas['TwoFactorPolicy'];

// The setting of the realm owner for all the organisations
export type TwoFactorRealmPolicy = Schemas['TwoFactorRealmPolicy'];

const TWO_FACTOR_KEY = 'two-factor';
const REALM_TWO_FACTOR_URL = '/api/admin/two-factor';

function orgPolicyUrl(org: string): string {
  return `/api/organisations/${encodeURIComponent(org)}/two-factor`;
}

export function useTwoFactorPolicy(org: string) {
  return useQuery({
    queryKey: [TWO_FACTOR_KEY, org],
    queryFn: () => getJson<TwoFactorPolicy>(orgPolicyUrl(org)),
  });
}

// For the org admin and the realm owner. Turning it on ends the sessions of every member; the core answers 409
// when turning it off while the realm owner imposes it.
export function useSetTwoFactorRequired(org: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (required: boolean) => putJson<TwoFactorPolicy>(orgPolicyUrl(org), { required }),
    onSuccess: (saved) => queryClient.setQueryData([TWO_FACTOR_KEY, org], saved),
  });
}

// Realm owner only: impose it on this organisation (the org admin can no longer turn it off)
export function useSetTwoFactorEnforced(org: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (enforced: boolean) =>
      putJson<TwoFactorPolicy>(`/api/admin/organisations/${encodeURIComponent(org)}/two-factor`, { enforced }),
    onSuccess: (saved) => queryClient.setQueryData([TWO_FACTOR_KEY, org], saved),
  });
}

export function useTwoFactorRealmPolicy() {
  return useQuery({
    queryKey: [TWO_FACTOR_KEY],
    queryFn: () => getJson<TwoFactorRealmPolicy>(REALM_TWO_FACTOR_URL),
  });
}

// Realm owner only. Walks through every organisation: a 409 naming a busy organisation means "repeat the call"
export function useSetTwoFactorAllOrganisations() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (allOrganisations: boolean) =>
      putJson<TwoFactorRealmPolicy>(REALM_TWO_FACTOR_URL, { allOrganisations }),
    // the policy of every organisation changed too (even on an error: the core may have done part of the work)
    onSettled: () => queryClient.invalidateQueries({ queryKey: [TWO_FACTOR_KEY] }),
  });
}
