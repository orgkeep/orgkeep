import { storedLanguage } from '../i18n';

// The login entry point of the backend. With a language chosen in the dashboard, Keycloak's login page is shown in it
// (ui_locales, forwarded by Quarkus, see application.properties). Without a choice, Keycloak follows the browser.
export function loginUrl(): string {
  const lang = storedLanguage();
  return lang ? `/api/auth/login?ui_locales=${lang}` : '/api/auth/login';
}
