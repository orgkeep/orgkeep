import { MantineProvider } from '@mantine/core';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { beforeEach, describe, expect, it } from 'vitest';
import i18n from '../i18n';
import type { OrgDetails } from '../api/organisations';
import { OrgHeader } from './OrganisationPage';

const DETAILS: OrgDetails = {
  id: 'id-1',
  name: 'acme',
  emailDomains: ['acme.test'],
  enabled: true,
  clientId: 'org-acme',
  clientUuid: 'uuid-1',
  groupId: 'group-1',
  owners: [],
  maxMembers: null,
  maxServiceAccounts: null,
  operation: null,
};

describe('OrgHeader', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('en');
  });

  function renderHeader(locked: boolean) {
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MantineProvider env="test">
          <MemoryRouter>
            <OrgHeader details={DETAILS} locked={locked} />
          </MemoryRouter>
        </MantineProvider>
      </QueryClientProvider>,
    );
  }

  it('enables the Realign teams button when no change of the organisation is in progress', () => {
    renderHeader(false);

    expect(screen.getByRole('button', { name: 'Realign teams' })).toBeEnabled();
  });

  it('disables the Realign teams button while the organisation is locked', () => {
    renderHeader(true);

    expect(screen.getByRole('button', { name: 'Realign teams' })).toBeDisabled();
  });
});
