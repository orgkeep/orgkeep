import type { LoginClient, UpdateLoginClientRequest } from '../../api/loginClient';

// The values of the login client form: without lightweightTokens, saved on its own by LightweightTokensSection
// (left out of the request, the core keeps the mode). homeUrl is never left out: an empty field removes it (sent as "")
export function toValues(client: LoginClient): UpdateLoginClientRequest {
  return {
    redirectUris: client.redirectUris,
    postLogoutRedirectUris: client.postLogoutRedirectUris,
    webOrigins: client.webOrigins,
    defaultCatalogs: client.defaultCatalogs,
    homeUrl: client.homeUrl ?? '',
  };
}
