import '@mantine/core/styles.css';
// initializes the translations before any component renders
import './i18n';

import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { createTheme, MantineProvider, v8CssVariablesResolver, type MantineColorSchemeManager } from '@mantine/core';
import { MutationCache, QueryCache, QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { BrowserRouter } from 'react-router';
import { ApiError, SessionExpiredError } from './api/http';
import { ORGANISATIONS_KEY } from './api/organisations';
import App from './App';
import { loginUrl } from './auth/login';

// The session expired (the backend answered 499): log in again. A full page navigation, not a fetch: the backend
// redirects to Keycloak, which often logs the user back in at once (its own session lasts longer), then comes back.
function onApiError(error: Error) {
  if (error instanceof SessionExpiredError) {
    window.location.assign(loginUrl());
  }
  // A 409 may mean "a change is in progress" (an organisation job started after the page loaded): read the status of
  // the organisations again, so the pages lock themselves. The component still shows the 409 itself.
  if (error instanceof ApiError && error.status === 409) {
    void queryClient.invalidateQueries({ queryKey: [ORGANISATIONS_KEY, 'status'] });
  }
}

// The colour scheme always follows the OS (prefers-color-scheme), nothing is stored. By default Mantine keeps the
// choice in localStorage, which would win over the OS: this manager remembers nothing, so there is never a stale value.
// With defaultColorScheme="auto" Mantine listens to the OS and switches live.
const osColorSchemeManager: MantineColorSchemeManager = {
  get: (defaultValue) => defaultValue,
  set: () => {},
  subscribe: () => {},
  unsubscribe: () => {},
  clear: () => {},
};

// Keeps the look of Mantine 8 after the move to Mantine 9: the radius (4px, "sm") and the colours of the "light"
// variant. The Keycloak login theme copies these Mantine 8 values, so the dashboard and the login page stay alike.
const theme = createTheme({ defaultRadius: 'sm' });

// Entry point: wires the "application context" once, a bit like a Spring @Configuration.
// MantineProvider gives the UI theme, QueryClientProvider gives the API cache to every component,
// BrowserRouter follows the URL of the browser to pick the page (see the routes in App.tsx).
const queryClient = new QueryClient({
  // called for the error of every query and every mutation, like a global exception handler
  queryCache: new QueryCache({ onError: onApiError }),
  mutationCache: new MutationCache({ onError: onApiError }),
  defaultOptions: {
    // retrying would only get 499 again
    queries: { retry: (failureCount, error) => !(error instanceof SessionExpiredError) && failureCount < 3 },
  },
});

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <MantineProvider
      theme={theme}
      cssVariablesResolver={v8CssVariablesResolver}
      defaultColorScheme="auto"
      colorSchemeManager={osColorSchemeManager}
    >
      <QueryClientProvider client={queryClient}>
        <BrowserRouter>
          <App />
        </BrowserRouter>
      </QueryClientProvider>
    </MantineProvider>
  </StrictMode>,
);
