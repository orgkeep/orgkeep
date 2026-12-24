import { MantineProvider } from '@mantine/core';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import i18n from '../i18n';
import type { UserGroup } from '../api/teams';
import TeamPage from './TeamPage';

function group(name: string, predefined: boolean): UserGroup {
  return { id: `g-${name}`, name, predefined, memberIds: [], serviceAccounts: [], managerIds: [], products: [], catalogRoles: [] };
}

function jsonResponse(body: unknown): Response {
  return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } });
}

describe('TeamPage managers section', () => {
  const fetchMock = vi.fn();

  beforeEach(async () => {
    await i18n.changeLanguage('en');
    fetchMock.mockReset();
    fetchMock.mockImplementation((url: string) => {
      if (url.endsWith('/user-groups')) {
        return Promise.resolve(jsonResponse([group('admin', true), group('users', true), group('sales', false)]));
      }
      if (url.endsWith('/status')) {
        return Promise.resolve(jsonResponse({ operation: null }));
      }
      if (url.includes('/members')) {
        return Promise.resolve(jsonResponse({ items: [], total: 0 }));
      }
      // managers, products, catalogs, service accounts: nothing
      return Promise.resolve(jsonResponse([]));
    });
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  function renderTeam(team: string) {
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <MantineProvider env="test">
          <MemoryRouter initialEntries={[`/orgs/acme/teams/${team}`]}>
            <Routes>
              <Route path="/orgs/:org/teams/:team" element={<TeamPage />} />
            </Routes>
          </MemoryRouter>
        </MantineProvider>
      </QueryClientProvider>,
    );
  }

  it('shows the Managers section on a normal team', async () => {
    renderTeam('sales');

    expect(await screen.findByText('Managers (0)')).toBeInTheDocument();
  });

  it.each(['admin', 'users'])('hides the Managers section on %s', async (team) => {
    renderTeam(team);

    // the page is loaded once its members section is there
    expect(await screen.findByText('Members (0)')).toBeInTheDocument();
    expect(screen.queryByText(/^Managers/)).not.toBeInTheDocument();
  });
});
