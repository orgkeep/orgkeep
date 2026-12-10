import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { deleteRequest, getJson, putJson } from './http';
import type { components } from './schema';

// The SMTP server of the realm (SmtpResource in orgkeep-core): the server Keycloak sends every email of the realm
// through (invitations, password resets, email verifications). The types are aliases of the generated ones (schema.d.ts, see
// `npm run api:generate`).
type Schemas = components['schemas'];
// username is set only when authentication is on, null otherwise. passwordSet: true when a password is stored, the
// password itself never leaves the core. managedByConfiguration: true while orgkeep.smtp.host (ORGKEEP_SMTP_HOST)
// sets this realm's server: PUT and DELETE then answer 409
export type SmtpServer = Schemas['SmtpServer'];

// password left out of the request = keep the stored password (see EmailServerTab); a value replaces it, ignored
// without username. fromDisplayName and username left out or blank = removed (no authentication for username).
export type UpdateSmtpRequest = Schemas['UpdateSmtpRequest'];

const SMTP_KEY = 'smtp';
const SMTP_URL = '/api/admin/smtp';

export function useSmtp() {
  return useQuery({
    queryKey: [SMTP_KEY],
    queryFn: () => getJson<SmtpServer>(SMTP_URL),
  });
}

export function useUpdateSmtp() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (request: UpdateSmtpRequest) => putJson<SmtpServer>(SMTP_URL, request),
    onSuccess: (saved) => queryClient.setQueryData([SMTP_KEY], saved),
  });
}

export function useDeleteSmtp() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: () => deleteRequest(SMTP_URL),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [SMTP_KEY] }),
  });
}
