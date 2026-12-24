import { MantineProvider } from '@mantine/core';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import i18n from '../i18n';
import ManagedTeamPage from './ManagedTeamPage';

const BASE = '/api/organisations/acme/user-groups/sales';

const BOB = { id: 'u2', username: 'bob', email: 'bob@acme.test', firstName: 'Bob', lastName: 'Durand', enabled: true };
const CARA = { id: 'u3', username: 'cara', email: 'cara@acme.test', firstName: 'Cara', lastName: 'Petit', enabled: true };

const SALES = {
  id: 'g1',
  name: 'sales',
  predefined: false,
  memberIds: ['u2'],
  serviceAccounts: [],
  managerIds: ['u1'],
  products: [],
  catalogRoles: [{ catalog: 'prod', role: 'reports' }],
};

function jsonResponse(body: unknown): Response {
  return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } });
}

describe('ManagedTeamPage', () => {
  const fetchMock = vi.fn();

  beforeEach(async () => {
    await i18n.changeLanguage('en');
    fetchMock.mockReset();
    fetchMock.mockImplementation((url: string, init: RequestInit) => {
      if (init.method !== 'GET') {
        return Promise.resolve(new Response(null, { status: 204 }));
      }
      if (url === BASE) {
        return Promise.resolve(jsonResponse(SALES));
      }
      if (url === `${BASE}/members`) {
        return Promise.resolve(jsonResponse([BOB]));
      }
      return Promise.resolve(jsonResponse({ items: [CARA], total: 1 }));
    });
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  function renderPage() {
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })}>
        <MantineProvider env="test">
          <MemoryRouter initialEntries={['/orgs/acme/my-teams/sales']}>
            <Routes>
              <Route path="/orgs/:org/my-teams/:team" element={<ManagedTeamPage />} />
            </Routes>
          </MemoryRouter>
        </MantineProvider>
      </QueryClientProvider>,
    );
  }

  function calls(): string[] {
    return fetchMock.mock.calls.map(([url, init]) => `${init.method} ${url}`);
  }

  it('shows the members and what the team gives, read only', async () => {
    renderPage();

    expect(await screen.findByText('Bob Durand')).toBeInTheDocument();
    expect(screen.getByText('resource_access.prod: reports')).toBeInTheDocument();
    // nothing to change what the team gives
    expect(screen.queryByRole('button', { name: 'Give a product' })).not.toBeInTheDocument();
  });

  it('asks for no candidate until something is typed', async () => {
    renderPage();
    await screen.findByText('Bob Durand');

    expect(calls().some((call) => call.includes('/candidates'))).toBe(false);
  });

  it('searches the candidates and adds the one chosen', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('Bob Durand');

    await user.type(screen.getByPlaceholderText(/Search a member/), 'cara');
    expect(await screen.findByText('Cara Petit')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Add' }));

    expect(calls()).toContain(`GET ${BASE}/candidates?search=cara&first=0&max=20`);
    expect(calls()).toContain(`PUT ${BASE}/members/u3`);
  });

  it('removes a member after a confirmation', async () => {
    const user = userEvent.setup();
    renderPage();

    await user.click(await screen.findByRole('button', { name: 'Remove' }));
    await user.click(screen.getAllByRole('button', { name: 'Remove' })[1]);

    expect(calls()).toContain(`DELETE ${BASE}/members/u2`);
  });

  it('shows the error of the core when the team cannot be read', async () => {
    fetchMock.mockImplementation(() =>
      Promise.resolve(
        new Response(JSON.stringify({ message: 'Forbidden' }), {
          status: 403,
          headers: { 'Content-Type': 'application/json' },
        }),
      ),
    );
    renderPage();

    expect(await screen.findByText(/Forbidden/)).toBeInTheDocument();
  });
});
