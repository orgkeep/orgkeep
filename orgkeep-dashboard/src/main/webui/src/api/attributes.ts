import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { deleteRequest, getJson, putJson } from './http';
import type { components } from './schema';

// The integrator attributes of an organisation (customer id, billing id...) and the keys exposed realm-wide in
// the tokens of the organisations' members and service accounts (OrgAttributesResource, AttributesResource and
// ExposedAttributesResource in orgkeep-core). The types of the records of org.orgkeep.api.model are aliases
// of the generated ones (schema.d.ts, see `npm run api:generate`).
type Schemas = components['schemas'];

// exposed: true when this key is exposed realm-wide: claim "org.<key>" in the member and service account tokens
export type OrgAttribute = Schemas['OrgAttribute'];

// The integrator attribute keys exposed realm-wide, sorted
export type ExposedAttributes = Schemas['ExposedAttributes'];

const ATTRIBUTES_KEY = 'orgAttributes';

function adminAttributesUrl(org: string): string {
  return `/api/admin/organisations/${encodeURIComponent(org)}/attributes`;
}

// Realm owner: every integrator attribute of the organisation, exposed or not
export function useOrgAttributes(org: string) {
  return useQuery({
    queryKey: [ATTRIBUTES_KEY, org],
    queryFn: () => getJson<OrgAttribute[]>(adminAttributesUrl(org)),
  });
}

// Creates the attribute or replaces its value. The key cannot be changed afterwards: editing only sends the value
export function useSetOrgAttribute(org: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ key, value }: { key: string; value: string }) =>
      putJson<OrgAttribute>(`${adminAttributesUrl(org)}/${encodeURIComponent(key)}`, { value }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [ATTRIBUTES_KEY, org] }),
  });
}

// Idempotent: removing an absent key is not an error
export function useDeleteOrgAttribute(org: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (key: string) => deleteRequest(`${adminAttributesUrl(org)}/${encodeURIComponent(key)}`),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [ATTRIBUTES_KEY, org] }),
  });
}

// Org admin (org-owner too) and the realm owner: the exposed attributes of their own organisation, read only.
// The non-exposed ones stay with the realm owner (useOrgAttributes above)
export function useExposedOrgAttributes(org: string) {
  return useQuery({
    queryKey: [ATTRIBUTES_KEY, org, 'exposed'],
    queryFn: () => getJson<OrgAttribute[]>(`/api/organisations/${encodeURIComponent(org)}/attributes`),
  });
}

const EXPOSED_ATTRIBUTES_KEY = 'exposedAttributes';
const EXPOSED_ATTRIBUTES_URL = '/api/admin/exposed-attributes';

// Realm owner: the keys exposed, realm-wide, in the tokens of every organisation's members and service accounts
export function useExposedAttributes() {
  return useQuery({
    queryKey: [EXPOSED_ATTRIBUTES_KEY],
    queryFn: () => getJson<ExposedAttributes>(EXPOSED_ATTRIBUTES_URL),
  });
}

// Replaces the whole set of exposed keys
export function useUpdateExposedAttributes() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (keys: string[]) => putJson<ExposedAttributes>(EXPOSED_ATTRIBUTES_URL, { keys }),
    // the answer is the set as saved: put it in the cache as is
    onSuccess: (saved) => queryClient.setQueryData([EXPOSED_ATTRIBUTES_KEY], saved),
  });
}
