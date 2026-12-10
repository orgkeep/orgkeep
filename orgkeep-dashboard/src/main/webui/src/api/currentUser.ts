import { useQuery } from '@tanstack/react-query';
import { getJson } from './http';
import type { components } from './schema';

type Schemas = components['schemas'];

// CurrentUserResource.CurrentUser on the Java side. username, fullName and email are null when not authenticated;
// orgRoles maps an org name to the roles in that org, e.g. { acme: ['org-admin', 'org-owner', 'org-user'] }
export type CurrentUser = Schemas['CurrentUser'];

export function useCurrentUser() {
  return useQuery({
    queryKey: ['current-user'],
    queryFn: () => getJson<CurrentUser>('/api/me'),
    // the user does not change while the page is open: login and logout reload the whole page
    staleTime: Infinity,
  });
}
