// Sets the colour scheme of the OS on <html> before the first paint, so a dark OS never sees a light flash.
// An external file on purpose: the CSP of the dashboard (default-src 'self') blocks inline scripts.
// Mantine reads the same attribute and keeps it up to date afterwards (see main.tsx).
document.documentElement.setAttribute(
  'data-mantine-color-scheme',
  window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light',
);
