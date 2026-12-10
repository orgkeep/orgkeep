import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { getJson, putJson } from './http';
import type { components } from './schema';

// Login theme endpoints (LoginThemeResource in orgkeep-core): the theme Keycloak shows on the login pages of the
// login client, picked by the realm owner among the themes installed on this Keycloak server. This is the realm
// owner's own branding, not Orgkeep's: white label only requires that it never reveal Orgkeep.

type Schemas = components['schemas'];

// theme null: Keycloak's own theme applies
export type LoginTheme = Schemas['LoginTheme'];

export type UpdateLoginThemeRequest = Schemas['UpdateLoginThemeRequest'];

const INSTALLED_LOGIN_THEMES_KEY = 'installed-login-themes';
const INSTALLED_LOGIN_THEMES_URL = '/api/admin/login-theme/installed';

export function useInstalledLoginThemes() {
  return useQuery({
    queryKey: [INSTALLED_LOGIN_THEMES_KEY],
    queryFn: () => getJson<string[]>(INSTALLED_LOGIN_THEMES_URL),
  });
}

const LOGIN_THEME_KEY = 'login-theme';
const LOGIN_THEME_URL = '/api/admin/login-theme';

export function useLoginTheme() {
  return useQuery({
    queryKey: [LOGIN_THEME_KEY],
    queryFn: () => getJson<LoginTheme>(LOGIN_THEME_URL),
  });
}

export function useUpdateLoginTheme() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (request: UpdateLoginThemeRequest) => putJson<LoginTheme>(LOGIN_THEME_URL, request),
    onSuccess: (saved) => queryClient.setQueryData([LOGIN_THEME_KEY], saved),
  });
}
