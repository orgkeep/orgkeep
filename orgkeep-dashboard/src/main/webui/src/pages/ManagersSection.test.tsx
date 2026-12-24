import { MantineProvider } from '@mantine/core';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import i18n from '../i18n';
import type { UserGroup } from '../api/teams';
import ManagersSection from './ManagersSection';

const ALICE = {
  id: 'u1',
  username: 'alice',
  email: 'alice@acme.test',
  firstName: 'Alice',
  lastName: 'Martin',
  enabled: true,
};

const CARA = { id: 'u3', username: 'cara', email: 'cara@acme.test', firstName: 'Cara', lastName: 'Petit', enabled: true };

const MANAGERS_URL = '/api/organisations/acme/user-groups/sales/managers';

function team(managerIds: string[]): UserGroup {
  return { id: 'g1', name: 'sales', predefined: false, memberIds: [], serviceAccounts: [], managerIds, products: [], catalogRoles: [] };
}

function jsonResponse(body: unknown): Response {
  return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } });
}

describe('ManagersSection', () => {
  const fetchMock = vi.fn();
  // what GET .../managers answers
  let managers: unknown[];

  beforeEach(async () => {
    await i18n.changeLanguage('en');
    managers = [ALICE];
    fetchMock.mockReset();
    fetchMock.mockImplementation((url: string, init: RequestInit) => {
      if (init.method !== 'GET') {
        return Promise.resolve(new Response(null, { status: 204 }));
      }
      if (url === MANAGERS_URL) {
        return Promise.resolve(jsonResponse(managers));
      }
      // the members of the org, for the picker
      return Promise.resolve(jsonResponse({ items: [ALICE, CARA], total: 2 }));
    });
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  function renderSection(current: UserGroup) {
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { mutations: { retry: false } } })}>
        <MantineProvider env="test">
          <ManagersSection org="acme" team={current} locked={false} />
        </MantineProvider>
      </QueryClientProvider>,
    );
  }

  function calls(): string[] {
    return fetchMock.mock.calls.map(([url, init]) => `${init.method} ${url}`);
  }

  it('lists the managers by name, with their count', async () => {
    renderSection(team(['u1']));

    expect(await screen.findByText('Alice Martin')).toBeInTheDocument();
    expect(screen.getByText('Managers (1)')).toBeInTheDocument();
    expect(calls()).toContain(`GET ${MANAGERS_URL}`);
  });

  it('says there is no manager once the core answered an empty list', async () => {
    managers = [];
    renderSection(team([]));

    expect(await screen.findByText('No manager for this team.')).toBeInTheDocument();
    expect(screen.getByText('Managers (0)')).toBeInTheDocument();
  });

  it('names the member picked as a manager', async () => {
    const user = userEvent.setup();
    renderSection(team(['u1']));
    await screen.findByText('Alice Martin');

    await user.click(screen.getByPlaceholderText('Name a manager'));
    // Alice is a manager already: only Cara is offered
    await user.click(await screen.findByRole('option', { name: 'Cara Petit' }));

    expect(calls()).toContain(`PUT ${MANAGERS_URL}/u3`);
  });

  it('removes a manager after a confirmation', async () => {
    const user = userEvent.setup();
    renderSection(team(['u1']));

    await user.click(await screen.findByRole('button', { name: 'Remove' }));
    expect(screen.getByText('Stop Alice Martin managing sales?')).toBeInTheDocument();
    // the confirm button of the modal is the second "Remove"
    await user.click(screen.getAllByRole('button', { name: 'Remove' })[1]);

    expect(calls()).toContain(`DELETE ${MANAGERS_URL}/u1`);
  });
});
