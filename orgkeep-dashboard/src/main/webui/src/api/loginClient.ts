import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { getJson, putJson } from './http';
import type { components } from './schema';

// The login client endpoints of the API of the core (LoginClientResource in orgkeep-core): the client the users of
// every organisation log in through, to the applications of the realm owner. Its clientId is the realm name.
// The types of the records of org.orgkeep.api.model are aliases of the generated ones (schema.d.ts, see
// `npm run api:generate`).
type Schemas = components['schemas'];

// issuer is the "iss" of the tokens: what the APIs of the realm owner check. consoleUrl is the Keycloak admin console
// of the realm, null when the realm owner has no access to it (SaaS). defaultCatalogs are the catalogs in every token
// of the client, the other ones only when an app asks for them (scope=<catalog>). lightweightTokens: the APIs of the
// realm owner read the roles and the catalogs by introspection. homeUrl is the client's baseUrl, the "Back to
// Application" link on Keycloak's last page after an invitation: null when not set
export type LoginClient = Schemas['LoginClient'];

// The three lists of URIs are replaced whole. lightweightTokens and homeUrl are optional: left out, the core keeps the
// current value; an empty homeUrl removes it
export type UpdateLoginClientRequest = Schemas['UpdateLoginClientRequest'];

// The client orgkeep-api (OrgkeepApiClientResource in orgkeep-core): the login client of the screens an integrator
// builds on the API of Orgkeep. No catalog in its tokens, never lightweight: only its URIs are set here.
export type OrgkeepApiClient = Schemas['OrgkeepApiClient'];

// The three lists are replaced whole
export type UpdateOrgkeepApiClientRequest = Schemas['UpdateOrgkeepApiClientRequest'];

const ORGKEEP_API_CLIENT_KEY = 'orgkeep-api-client';
const ORGKEEP_API_CLIENT_URL = '/api/admin/orgkeep-api-client';

export function useOrgkeepApiClient() {
  return useQuery({
    queryKey: [ORGKEEP_API_CLIENT_KEY],
    queryFn: () => getJson<OrgkeepApiClient>(ORGKEEP_API_CLIENT_URL),
  });
}

export function useUpdateOrgkeepApiClient() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (request: UpdateOrgkeepApiClientRequest) =>
      putJson<OrgkeepApiClient>(ORGKEEP_API_CLIENT_URL, request),
    onSuccess: (saved) => queryClient.setQueryData([ORGKEEP_API_CLIENT_KEY], saved),
  });
}

const LOGIN_CLIENT_KEY = 'login-client';
const LOGIN_CLIENT_URL = '/api/admin/login-client';

export function useLoginClient() {
  return useQuery({
    queryKey: [LOGIN_CLIENT_KEY],
    queryFn: () => getJson<LoginClient>(LOGIN_CLIENT_URL),
  });
}

export function useUpdateLoginClient() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (request: UpdateLoginClientRequest) => putJson<LoginClient>(LOGIN_CLIENT_URL, request),
    // the answer is the client as saved (Keycloak may reorder the URIs): put it in the cache as is
    onSuccess: (saved) => queryClient.setQueryData([LOGIN_CLIENT_KEY], saved),
  });
}

// The default of the service accounts created afterwards (ServiceAccountDefaultsResource in orgkeep-core): the
// existing service accounts do not change, each one has its own mode (api/serviceAccounts.ts)
export type ServiceAccountDefaults = Schemas['ServiceAccountSettings'];

const SERVICE_ACCOUNT_DEFAULTS_KEY = 'service-account-defaults';
const SERVICE_ACCOUNT_DEFAULTS_URL = '/api/admin/service-accounts/settings';

export function useServiceAccountDefaults() {
  return useQuery({
    queryKey: [SERVICE_ACCOUNT_DEFAULTS_KEY],
    queryFn: () => getJson<ServiceAccountDefaults>(SERVICE_ACCOUNT_DEFAULTS_URL),
  });
}

export function useUpdateServiceAccountDefaults() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (request: ServiceAccountDefaults) =>
      putJson<ServiceAccountDefaults>(SERVICE_ACCOUNT_DEFAULTS_URL, request),
    onSuccess: (saved) => queryClient.setQueryData([SERVICE_ACCOUNT_DEFAULTS_KEY], saved),
  });
}
