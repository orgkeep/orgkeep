import '@mantine/core/styles.css';
// initializes the translations before any component renders
import './i18n';

import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { MantineProvider, type MantineColorSchemeManager } from '@mantine/core';
import { MutationCache, QueryCache, QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { BrowserRouter } from 'react-router';
import { SessionExpiredError } from './api/http';
import App from './App';
import { loginUrl } from './auth/login';

// The session expired (the backend answered 499): log in again. A full page navigation, not a fetch: the backend
// redirects to Keycloak, which often logs the user back in at once (its own session lasts longer), then comes back.
function onApiError(error: Error) {
  if (error instanceof SessionExpiredError) {
    window.location.assign(loginUrl());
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
    <MantineProvider defaultColorScheme="auto" colorSchemeManager={osColorSchemeManager}>
      <QueryClientProvider client={queryClient}>
        <BrowserRouter>
          <App />
        </BrowserRouter>
      </QueryClientProvider>
    </MantineProvider>
  </StrictMode>,
);
