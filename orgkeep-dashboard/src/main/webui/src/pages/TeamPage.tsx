import { useEffect, useState } from 'react';
import {
  Alert,
  Anchor,
  Badge,
  Breadcrumbs,
  Button,
  Center,
  Group,
  Loader,
  Pagination,
  Select,
  Stack,
  Table,
  Text,
  Title,
} from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { useTranslation } from 'react-i18next';
import { Link, useParams } from 'react-router';
import { PAGE_SIZE, type OrgMember, useOrgLock, useOrgMembers } from '../api/organisations';
import { productKey } from '../api/products';
import { useServiceAccounts } from '../api/serviceAccounts';
import {
  type AvailableProduct,
  type GrantableRole,
  type TeamCatalogRole,
  type TeamProduct,
  type UserGroup,
  useAddTeamMember,
  useAddTeamServiceAccount,
  useAvailableProducts,
  useGrantableRoles,
  useGrantCatalogRole,
  useRemoveTeamMember,
  useRemoveTeamServiceAccount,
  useRevokeCatalogRole,
  useRevokeProduct,
  useUserGroups,
} from '../api/teams';
import ConfirmModal from '../components/ConfirmModal';
import OrgOperationNotice from '../components/OrgOperationNotice';
import TokenPreviewModal from '../components/TokenPreviewModal';
import GrantProductModal from './GrantProductModal';
import ManagersSection from './ManagersSection';
import { personName } from './personName';

interface TeamPageProps {
  // true for the realm owner (/organisations/:org/teams/:team): the realm owner manages the team like an org admin
  // (the core allows it), so that a demo needs no switch of account, and also gets the token preview of the members
  realmOwner?: boolean;
}

// The detail of a team: its members, the products it gives and its catalog roles.
// Three sections on one page: a team has few of each, and the org admin configures them together.
export default function TeamPage({ realmOwner = false }: TeamPageProps) {
  const { t } = useTranslation();
  // the :org and :team parts of the route /orgs/:org/teams/:team (or /organisations/:org/teams/:team)
  const org = useParams().org!;
  const teamName = useParams().team!;
  // true while a job disables or enables the org: the actions below are disabled (the core would answer 409)
  const { operation, locked } = useOrgLock(org);
  // where the list of the teams is: the page of the org admins, or the Teams tab of the org for the realm owner
  const teamsPath = realmOwner ? `/organisations/${org}?tab=teams` : `/orgs/${org}/teams`;
  // the core lists the groups of the org, not one group: the team is picked from the list
  const { data: teams, isPending, error } = useUserGroups(org);

  if (isPending) {
    return (
      <Center py="xl">
        <Loader />
      </Center>
    );
  }
  if (error) {
    return (
      <Alert color="red" title={t('teams.loadError', { org })} maw={1100}>
        {error.message}
      </Alert>
    );
  }
  const team = teams.find((group) => group.name === teamName);
  if (!team) {
    // e.g. a name typed in the URL, or a team deleted in another tab
    return (
      <Alert color="red" title={t('team.notFound', { team: teamName })} maw={1100}>
        <Anchor component={Link} to={teamsPath}>
          {t('team.backToTeams')}
        </Anchor>
      </Alert>
    );
  }

  return (
    <Stack maw={1100} gap="xl">
      <Stack gap="xs">
        <Breadcrumbs>
          <Anchor component={Link} to={teamsPath}>
            {t('teams.title', { org })}
          </Anchor>
          <Text ff="monospace">{team.name}</Text>
        </Breadcrumbs>
        <Group gap="sm">
          <Title order={2} ff="monospace">
            {team.name}
          </Title>
          {team.predefined && (
            <Badge variant="light" color="gray">
              {t('teams.predefined')}
            </Badge>
          )}
        </Group>
        <Text c="dimmed">{t(team.name === 'users' ? 'team.usersHint' : 'team.hint')}</Text>
        {realmOwner && <Alert color="gray">{t('team.realmOwnerHint', { org })}</Alert>}
        <OrgOperationNotice operation={operation} />
      </Stack>

      <MembersSection org={org} team={team} realmOwner={realmOwner} locked={locked} />
      {/* admin and users take no manager and no service account (the core answers 409): no section there */}
      {!team.predefined && <ManagersSection org={org} team={team} locked={locked} />}
      {!team.predefined && <ServiceAccountsSection org={org} team={team} locked={locked} />}
      <ProductsSection org={org} team={team} locked={locked} />
      <CatalogRolesSection org={org} team={team} locked={locked} />
    </Stack>
  );
}

interface SectionProps {
  org: string;
  team: UserGroup;
  // a job of the org runs: its actions are disabled
  locked: boolean;
}

// The members of the team, read with ?team= (paged by the core, 20 per page): everyone in it, service accounts
// excluded
function MembersSection({ org, team, realmOwner, locked }: SectionProps & { realmOwner: boolean }) {
  const { t } = useTranslation();
  const [page, setPage] = useState(1);
  const { data: teamMembers } = useOrgMembers(org, { team: team.name, page });
  const addMember = useAddTeamMember(org, team.name);
  const removeMember = useRemoveTeamMember(org, team.name);
  const [removeTarget, setRemoveTarget] = useState<OrgMember | null>(null);
  // the token preview is for the realm owner only (/organisations/:org/teams/:team)
  const [previewTarget, setPreviewTarget] = useState<OrgMember | null>(null);

  const members = teamMembers?.items ?? [];
  const totalPages = teamMembers ? Math.ceil(teamMembers.total / PAGE_SIZE) : 0;

  // Removing the last member of the last page (or a team changing underneath) must not leave the page stuck past
  // the end, showing an empty table with no way back to the previous page (same dead end as OrgMembersPage)
  useEffect(() => {
    if (totalPages > 0 && page > totalPages) {
      setPage(totalPages);
    }
  }, [totalPages, page]);

  function closeRemoveConfirm() {
    removeMember.reset();
    setRemoveTarget(null);
  }

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={3}>{t('team.members.title', { count: teamMembers?.total ?? members.length })}</Title>
        {/* every member stays in users: nobody to add there */}
        {team.name !== 'users' && (
          <AddMemberPicker
            org={org}
            excludeIds={team.memberIds}
            onAdd={(userId) => addMember.mutate(userId)}
            disabled={locked}
          />
        )}
      </Group>
      {addMember.error && (
        <Alert color="red" title={t('common.failed')} withCloseButton onClose={() => addMember.reset()}>
          {addMember.error.message}
        </Alert>
      )}

      {members.length === 0 ? (
        <Text c="dimmed">{t('team.members.empty')}</Text>
      ) : (
        <Table withTableBorder>
          <Table.Tbody>
            {members.map((member) => (
              <Table.Tr key={member.id}>
                <Table.Td fw={500}>{personName(member)}</Table.Td>
                <Table.Td c="dimmed">{member.email}</Table.Td>
                <Table.Td>
                  <Group justify="flex-end">
                    {realmOwner && (
                      <Button variant="subtle" size="xs" onClick={() => setPreviewTarget(member)}>
                        {t('tokenPreview.button')}
                      </Button>
                    )}
                    {/* the core refuses it for users (409): every member of the org stays in it */}
                    {team.name !== 'users' && (
                      <Button variant="subtle" size="xs" color="red" disabled={locked} onClick={() => setRemoveTarget(member)}>
                        {t('common.remove')}
                      </Button>
                    )}
                  </Group>
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      )}

      {totalPages > 1 && (
        <Group justify="center">
          <Pagination value={page} onChange={setPage} total={totalPages} />
        </Group>
      )}

      <ConfirmModal
        opened={removeTarget !== null}
        title={t('team.members.removeTitle', { member: removeTarget ? personName(removeTarget) : '', team: team.name })}
        message={t('team.members.removeMessage')}
        confirmLabel={t('common.remove')}
        pending={removeMember.isPending}
        error={removeMember.error}
        onConfirm={() => removeTarget && removeMember.mutate(removeTarget.id, { onSuccess: closeRemoveConfirm })}
        onClose={closeRemoveConfirm}
      />

      {realmOwner && (
        <TokenPreviewModal
          key={previewTarget?.id ?? 'preview-closed'}
          org={org}
          member={previewTarget}
          onClose={() => setPreviewTarget(null)}
        />
      )}
    </Stack>
  );
}

// A searchable picker of a member of the org to add to the team: ?search= (max 20), excludeIds (team.memberIds)
// left out on the client. A Select used as an action: it never keeps a value
function AddMemberPicker({
  org,
  excludeIds,
  onAdd,
  disabled,
}: {
  org: string;
  excludeIds: string[];
  onAdd: (userId: string) => void;
  disabled: boolean;
}) {
  const { t } = useTranslation();
  const [search, setSearch] = useState('');
  const [debouncedSearch] = useDebouncedValue(search.trim(), 300);
  const { data: candidates } = useOrgMembers(org, { search: debouncedSearch, max: 20 });
  const options = (candidates?.items ?? []).filter((member) => !excludeIds.includes(member.id));

  return (
    <Select
      placeholder={t('team.members.add')}
      data={options.map((member) => ({ value: member.id, label: personName(member) }))}
      value={null}
      onChange={(userId) => userId && onAdd(userId)}
      searchable
      searchValue={search}
      onSearchChange={setSearch}
      disabled={disabled}
      w={280}
    />
  );
}

// The service accounts of the org in the team: they get what the team gives, like its members
function ServiceAccountsSection({ org, team, locked }: SectionProps) {
  const { t } = useTranslation();
  const { data: accounts } = useServiceAccounts(org);
  const add = useAddTeamServiceAccount(org, team.name);
  const remove = useRemoveTeamServiceAccount(org, team.name);

  const others = (accounts ?? []).filter((account) => !team.serviceAccounts.includes(account.name));
  const error = add.error ?? remove.error;
  // people and applications in the same team share its pools: the core allows it, the alert only explains it
  const mixed = team.serviceAccounts.length > 0 && team.memberIds.length > 0;

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={3}>{t('team.serviceAccounts.title', { count: team.serviceAccounts.length })}</Title>
        {others.length > 0 && (
          <Select
            placeholder={t('team.serviceAccounts.add')}
            data={others.map((account) => account.name)}
            // a Select used as an action: it never keeps a value
            value={null}
            onChange={(name) => name && add.mutate(name)}
            searchable
            disabled={add.isPending || locked}
            w={280}
          />
        )}
      </Group>
      <Text c="dimmed" size="sm">
        {t('team.serviceAccounts.hint')}
      </Text>
      {accounts && accounts.length === 0 && <Text c="dimmed">{t('team.serviceAccounts.noneInOrg')}</Text>}
      {mixed && (
        <Alert color="blue" title={t('team.serviceAccounts.mixedTitle')}>
          {t('team.serviceAccounts.mixedMessage')}
        </Alert>
      )}
      {error && (
        <Alert
          color="red"
          title={t('common.failed')}
          withCloseButton
          onClose={() => {
            add.reset();
            remove.reset();
          }}
        >
          {error.message}
        </Alert>
      )}

      {team.serviceAccounts.length === 0 ? (
        <Text c="dimmed">{t('team.serviceAccounts.empty')}</Text>
      ) : (
        <Table withTableBorder>
          <Table.Tbody>
            {team.serviceAccounts.map((name) => (
              <Table.Tr key={name}>
                <Table.Td ff="monospace" fw={500}>
                  {name}
                </Table.Td>
                <Table.Td>
                  <Group justify="flex-end">
                    <Button
                      variant="subtle"
                      size="xs"
                      color="red"
                      disabled={locked}
                      loading={remove.isPending && remove.variables === name}
                      onClick={() => remove.mutate(name)}
                    >
                      {t('common.remove')}
                    </Button>
                  </Group>
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      )}
    </Stack>
  );
}

// The products the team gives, with their features and quota of team
function ProductsSection({ org, team, locked }: SectionProps) {
  const { t, i18n } = useTranslation();
  const { data: available } = useAvailableProducts(org);
  const revokeProduct = useRevokeProduct(org, team.name);
  // null = closed, 'new' = "Give a product", a product = "Edit" of what the team gives of it
  const [grantTarget, setGrantTarget] = useState<TeamProduct | 'new' | null>(null);
  const [removeTarget, setRemoveTarget] = useState<TeamProduct | null>(null);
  const numberFormat = new Intl.NumberFormat(i18n.language);

  function offer(given: TeamProduct): AvailableProduct | undefined {
    return available?.find((p) => p.catalog === given.catalog && p.product === given.product);
  }

  function displayName(given: TeamProduct): string {
    return offer(given)?.displayName ?? given.product;
  }

  function closeRemoveConfirm() {
    revokeProduct.reset();
    setRemoveTarget(null);
  }

  const givenKeys = team.products.map((p) => productKey(p.catalog, p.product));
  const left = (available ?? []).filter((p) => !givenKeys.includes(productKey(p.catalog, p.product)));

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={3}>{t('team.products.title', { count: team.products.length })}</Title>
        <Button onClick={() => setGrantTarget('new')} disabled={left.length === 0 || locked}>
          {t('team.products.give')}
        </Button>
      </Group>
      {available && available.length === 0 && <Text c="dimmed">{t('team.products.noneAssigned')}</Text>}

      {team.products.length === 0 ? (
        <Text c="dimmed">{t('team.products.empty')}</Text>
      ) : (
        <Table.ScrollContainer minWidth={720}>
          <Table withTableBorder>
            <Table.Thead>
              <Table.Tr>
                <Table.Th>{t('team.products.columns.product')}</Table.Th>
                <Table.Th>{t('team.products.columns.features')}</Table.Th>
                <Table.Th ta="right">{t('team.products.columns.quota')}</Table.Th>
                <Table.Th />
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {team.products.map((given) => (
                <Table.Tr key={productKey(given.catalog, given.product)}>
                  <Table.Td>
                    <Text fw={500}>{displayName(given)}</Text>
                    <Text size="xs" c="dimmed" ff="monospace">
                      {productKey(given.catalog, given.product)}
                    </Text>
                  </Table.Td>
                  <Table.Td>
                    {given.features === null && (
                      <Badge variant="outline" mr={4}>
                        {t('team.products.allFeatures')}
                      </Badge>
                    )}
                    {given.effectiveFeatures.length === 0 && given.features !== null
                      ? '-'
                      : given.effectiveFeatures.map((feature) => (
                          <Badge key={feature} variant="light" mr={4} tt="none">
                            {feature}
                          </Badge>
                        ))}
                  </Table.Td>
                  <Table.Td ta="right">
                    {offer(given)?.metered ? (
                      // a metered product: one short line per metered feature with a quota of team, the other
                      // features only use the pool of the org
                      Object.keys(given.featureQuotas).length === 0 ? (
                        t('team.products.orgPoolPerFeature')
                      ) : (
                        Object.entries(given.featureQuotas).map(([feature, quota]) => (
                          <Text key={feature} size="sm">
                            {t('team.products.featureQuota', {
                              feature,
                              quota: numberFormat.format(quota.quota),
                              cycle: t(`orgDetail.cycles.${quota.cycle}`),
                            })}
                          </Text>
                        ))
                      )
                    ) : given.quota === null || given.cycle === null ? (
                      t('team.products.orgPoolOnly') + (offer(given)?.limit === 'SOFT' ? t('team.softSuffix') : '')
                    ) : (
                      t('team.products.quota', {
                        quota: numberFormat.format(given.quota),
                        cycle: t(`orgDetail.cycles.${given.cycle}`),
                      })
                    )}
                  </Table.Td>
                  <Table.Td>
                    <Group gap="xs" justify="flex-end" wrap="nowrap">
                      <Button variant="subtle" size="xs" disabled={locked} onClick={() => setGrantTarget(given)}>
                        {t('common.edit')}
                      </Button>
                      <Button variant="subtle" size="xs" color="red" disabled={locked} onClick={() => setRemoveTarget(given)}>
                        {t('common.remove')}
                      </Button>
                    </Group>
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        </Table.ScrollContainer>
      )}

      {/* key: a new key creates a new component, so the form starts from the values of the chosen product */}
      <GrantProductModal
        key={grantTarget === 'new' || grantTarget === null ? 'new' : productKey(grantTarget.catalog, grantTarget.product)}
        org={org}
        team={team.name}
        opened={grantTarget !== null}
        onClose={() => setGrantTarget(null)}
        available={grantTarget === 'new' ? left : available ?? []}
        current={grantTarget === 'new' ? null : grantTarget}
      />

      <ConfirmModal
        opened={removeTarget !== null}
        title={t('team.products.removeTitle', { product: removeTarget ? displayName(removeTarget) : '' })}
        message={t('team.products.removeMessage')}
        confirmLabel={t('common.remove')}
        pending={revokeProduct.isPending}
        error={revokeProduct.error}
        onConfirm={() =>
          removeTarget &&
          revokeProduct.mutate(
            { catalog: removeTarget.catalog, product: removeTarget.product },
            { onSuccess: closeRemoveConfirm },
          )
        }
        onClose={closeRemoveConfirm}
      />
    </Stack>
  );
}

// The catalog roles the team gives: those the realm owner made grantable, in the catalogs of the org
function CatalogRolesSection({ org, team, locked }: SectionProps) {
  const { t } = useTranslation();
  const { data: grantable } = useGrantableRoles(org);
  const grantRole = useGrantCatalogRole(org, team.name);
  const revokeRole = useRevokeCatalogRole(org, team.name);

  // "catalog/role" as the value of the Select: a role name may exist in several catalogs
  function roleKey(role: { catalog: string; name: string }): string {
    return `${role.catalog}/${role.name}`;
  }

  function label(given: TeamCatalogRole): string {
    const role = grantable?.find((r: GrantableRole) => r.catalog === given.catalog && r.name === given.role);
    return role?.displayName ?? given.role;
  }

  const givenKeys = team.catalogRoles.map((r) => roleKey({ catalog: r.catalog, name: r.role }));
  const left = (grantable ?? []).filter((role) => !givenKeys.includes(roleKey(role)));

  function grant(key: string | null) {
    if (key) {
      const [catalog, role] = key.split('/');
      grantRole.mutate({ catalog, role });
    }
  }

  const error = grantRole.error ?? revokeRole.error;

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={3}>{t('team.catalogRoles.title', { count: team.catalogRoles.length })}</Title>
        {left.length > 0 && (
          <Select
            placeholder={t('team.catalogRoles.add')}
            // grouped by catalog, like the products: [{ group: 'prod', items: [...] }]
            data={Array.from(new Set(left.map((role) => role.catalog))).map((catalog) => ({
              group: catalog,
              items: left
                .filter((role) => role.catalog === catalog)
                .map((role) => ({ value: roleKey(role), label: role.displayName ?? role.name })),
            }))}
            value={null}
            onChange={grant}
            disabled={locked}
            w={280}
          />
        )}
      </Group>
      <Text c="dimmed" size="sm">
        {t('team.catalogRoles.hint')}
      </Text>
      {error && (
        <Alert
          color="red"
          title={t('common.failed')}
          withCloseButton
          onClose={() => {
            grantRole.reset();
            revokeRole.reset();
          }}
        >
          {error.message}
        </Alert>
      )}

      {team.catalogRoles.length === 0 ? (
        <Text c="dimmed">{t('team.catalogRoles.empty')}</Text>
      ) : (
        <Table withTableBorder>
          <Table.Tbody>
            {team.catalogRoles.map((given) => (
              <Table.Tr key={`${given.catalog}/${given.role}`}>
                <Table.Td fw={500}>{label(given)}</Table.Td>
                <Table.Td c="dimmed" ff="monospace" fz="sm">
                  resource_access.{given.catalog}: {given.role}
                </Table.Td>
                <Table.Td>
                  <Group justify="flex-end">
                    <Button
                      variant="subtle"
                      size="xs"
                      color="red"
                      disabled={locked}
                      loading={revokeRole.isPending && revokeRole.variables?.role === given.role}
                      onClick={() => revokeRole.mutate({ catalog: given.catalog, role: given.role })}
                    >
                      {t('common.remove')}
                    </Button>
                  </Group>
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      )}
    </Stack>
  );
}
