import type { TFunction } from 'i18next';
import { describe, expect, it } from 'vitest';
import type { CurrentUser } from '../api/currentUser';
import { managedOrgs, managedTeams } from '../auth/roles';
import { buildMenu } from './menu';

// The keys come back as they are: enough to tell the entries apart
const t = ((key: string) => key) as TFunction;

function user(orgRoles: Record<string, string[]>): CurrentUser {
  return { authenticated: true, username: 'paul', fullName: null, email: null, realmRoles: [], orgRoles };
}

function paths(current: CurrentUser): string[] {
  return buildMenu(current, t).flatMap((section) => section.items.map((item) => item.path));
}

describe('managedTeams and managedOrgs', () => {
  it('reads the team-manager roles of the org, sorted, without the prefix', () => {
    const paul = user({ acme: ['org-user', 'team-manager:sales', 'team-manager:ops'], other: ['org-user'] });

    expect(managedTeams(paul, 'acme')).toEqual(['ops', 'sales']);
    expect(managedTeams(paul, 'other')).toEqual([]);
    expect(managedTeams(paul, 'unknown')).toEqual([]);
    expect(managedOrgs(paul)).toEqual(['acme']);
  });
});

describe('My teams menu entry', () => {
  it('is shown to a user who manages a team without being an org admin', () => {
    expect(paths(user({ acme: ['org-user', 'team-manager:sales'] }))).toContain('/orgs/acme/my-teams');
  });

  it('is not shown to a simple member', () => {
    expect(paths(user({ acme: ['org-user'] }))).not.toContain('/orgs/acme/my-teams');
  });

  it('is not shown to an org admin, who has Teams', () => {
    const admin = paths(user({ acme: ['org-admin', 'org-user', 'team-manager:sales'] }));

    expect(admin).toContain('/orgs/acme/teams');
    expect(admin).not.toContain('/orgs/acme/my-teams');
  });
});
