import { MantineProvider } from '@mantine/core';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import i18n from '../i18n';
import type { RealignReport } from '../api/organisations';
import RealignTeamsModal from './RealignTeamsModal';

const SALES = {
  path: '/acme/user-groups/sales',
  rolesGranted: [{ client: 'prod', role: 'billing:search' }],
  rolesRevoked: [{ client: null, role: 'beta' }],
  attributesWritten: ['prod.billing.quotas'],
  attributesRemoved: ['attr.contract_id'],
};

function report(overrides: Partial<RealignReport>): RealignReport {
  return { organisation: 'acme', applied: false, groups: [], warnings: [], ...overrides };
}

// A fake answer of the core, like a mocked REST client in a Mockito test
function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

describe('RealignTeamsModal', () => {
  const fetchMock = vi.fn();

  beforeEach(async () => {
    await i18n.changeLanguage('en');
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  function renderModal() {
    const queryClient = new QueryClient({ defaultOptions: { mutations: { retry: false } } });
    render(
      <QueryClientProvider client={queryClient}>
        <MantineProvider env="test">
          <RealignTeamsModal org="acme" opened onClose={() => {}} />
        </MantineProvider>
      </QueryClientProvider>,
    );
  }

  // the URLs called, with their method: "POST /api/...?dryRun=true"
  function calls(): string[] {
    return fetchMock.mock.calls.map(([url, init]) => `${init.method} ${url}`);
  }

  it('runs a dry run on open and shows the changes of each group', async () => {
    fetchMock.mockResolvedValue(jsonResponse(200, report({ groups: [SALES] })));
    renderModal();

    expect(await screen.findByText('/acme/user-groups/sales')).toBeInTheDocument();
    expect(calls()).toEqual(['POST /api/admin/organisations/acme/realign?dryRun=true']);
    expect(screen.getByText('prod / billing:search')).toBeInTheDocument();
    expect(screen.getByText('beta (realm)')).toBeInTheDocument();
    expect(screen.getByText('prod.billing.quotas')).toBeInTheDocument();
    expect(screen.getByText('attr.contract_id')).toBeInTheDocument();
    expect(screen.getByText('Roles to grant')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Apply' })).toBeInTheDocument();
  });

  it('says everything is aligned, without an Apply button, when there is nothing to change', async () => {
    fetchMock.mockResolvedValue(jsonResponse(200, report({})));
    renderModal();

    expect(await screen.findByText('Everything is aligned.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Apply' })).not.toBeInTheDocument();
  });

  it('applies the realign and shows the applied report', async () => {
    const user = userEvent.setup();
    fetchMock
      .mockResolvedValueOnce(jsonResponse(200, report({ groups: [SALES] })))
      .mockResolvedValueOnce(jsonResponse(200, report({ applied: true, groups: [SALES] })));
    renderModal();

    await user.click(await screen.findByRole('button', { name: 'Apply' }));

    expect(await screen.findByText('The teams were realigned.')).toBeInTheDocument();
    expect(calls()).toEqual([
      'POST /api/admin/organisations/acme/realign?dryRun=true',
      'POST /api/admin/organisations/acme/realign?dryRun=false',
    ]);
    expect(screen.getByText('Roles granted')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Apply' })).not.toBeInTheDocument();
  });

  it('shows the explanation of each warning code', async () => {
    fetchMock.mockResolvedValue(
      jsonResponse(
        200,
        report({
          groups: [SALES],
          warnings: [
            { path: '/acme/user-groups/sales/interns', code: 'SUBGROUP', role: null },
            { path: '/acme/user-groups/sales', code: 'ROLE_NOT_REMOVABLE', role: { client: 'realm-management', role: 'manage-users' } },
            { path: '/acme/catalogs/prod', code: 'CATALOG_UNREADABLE', role: null },
          ],
        }),
      ),
    );
    renderModal();

    expect(await screen.findByText(/Subgroup created outside Orgkeep/)).toBeInTheDocument();
    expect(screen.getByText(/Keycloak refused to remove this role/)).toBeInTheDocument();
    expect(screen.getByText(/could not be read/)).toBeInTheDocument();
    expect(screen.getByText(/realm-management \/ manage-users/)).toBeInTheDocument();
  });

  it('shows the message of the core on a 409 and keeps Apply to retry', async () => {
    const user = userEvent.setup();
    fetchMock
      .mockResolvedValueOnce(jsonResponse(200, report({ groups: [SALES] })))
      .mockResolvedValueOnce(jsonResponse(409, { message: 'A change of the organisation is in progress' }));
    renderModal();

    await user.click(await screen.findByRole('button', { name: 'Apply' }));

    expect(await screen.findByText('A change of the organisation is in progress')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Apply' })).toBeInTheDocument();
    expect(screen.getByText('/acme/user-groups/sales')).toBeInTheDocument();
  });

  it('offers to try again when the dry run fails', async () => {
    const user = userEvent.setup();
    fetchMock
      .mockResolvedValueOnce(jsonResponse(500, { message: 'Keycloak is down' }))
      .mockResolvedValueOnce(jsonResponse(200, report({})));
    renderModal();

    expect(await screen.findByText('Keycloak is down')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Try again' }));

    expect(await screen.findByText('Everything is aligned.')).toBeInTheDocument();
  });
});
