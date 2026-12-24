import type { CurrentUser } from '../api/currentUser';

// Role names, as defined by orgkeep-core (RealmRole and OrgRole enums).
const REALM_OWNER = 'realm-owner';
const ORG_ADMIN = 'org-admin';
const TEAM_MANAGER_PREFIX = 'team-manager:';

// These checks only decide what the front shows. The real access control stays in the backend,
// which checks the roles on every call: hiding a link is not a security measure.

export function isRealmOwner(user: CurrentUser): boolean {
  return user.realmRoles.includes(REALM_OWNER);
}

// The orgs the user administers. Keycloak gives the effective roles, so an org owner has org-admin too.
export function administeredOrgs(user: CurrentUser): string[] {
  return Object.keys(user.orgRoles).filter((org) => user.orgRoles[org].includes(ORG_ADMIN));
}

// The teams the user manages in an org, sorted: the team-manager:<team> roles of org-<org>, without the prefix.
// /api/me gives every role of the org client, the core checks the role again on each call.
export function managedTeams(user: CurrentUser, org: string): string[] {
  return (user.orgRoles[org] ?? [])
    .filter((role) => role.startsWith(TEAM_MANAGER_PREFIX))
    .map((role) => role.substring(TEAM_MANAGER_PREFIX.length))
    .sort();
}

// The orgs where the user manages at least one team
export function managedOrgs(user: CurrentUser): string[] {
  return Object.keys(user.orgRoles).filter((org) => managedTeams(user, org).length > 0);
}
