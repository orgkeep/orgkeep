import { useQuery } from '@tanstack/react-query';
import { getJson } from './http';
import type { components } from './schema';

type Schemas = components['schemas'];

// ServerInfoResource.ServerInfo on the Java side
export type ServerInfo = Schemas['ServerInfo'];

// TanStack Query calls the function, caches the result under the key
// and exposes loading / error states, so components never deal with fetch directly.
export function useServerInfo() {
  return useQuery({ queryKey: ['server-info'], queryFn: () => getJson<ServerInfo>('/api/info') });
}
