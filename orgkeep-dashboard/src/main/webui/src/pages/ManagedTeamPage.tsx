import { useState } from 'react';
import { Alert, Anchor, Badge, Breadcrumbs, Button, Center, Group, Loader, Stack, Table, Text, TextInput, Title } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { useTranslation } from 'react-i18next';
import { Link, useParams } from 'react-router';
import { productKey } from '../api/products';
import {
  type TeamMember,
  type UserGroup,
  useAddTeamMember,
  useManagedTeam,
  useManagedTeamMembers,
  useRemoveTeamMember,
  useTeamCandidates,
} from '../api/teams';
import ConfirmModal from '../components/ConfirmModal';
import { personName } from './personName';

// The page of a team the user manages (route /orgs/:org/my-teams/:team): what the team gives, read only, and its
// members, which the manager adds and removes. No service account, no product, no role to change here: the core
// would answer 403.
export default function ManagedTeamPage() {
  const { t } = useTranslation();
  const org = useParams().org!;
  const teamName = useParams().team!;
  const { data: team, isPending, error } = useManagedTeam(org, teamName);

  if (isPending) {
    return (
      <Center py="xl">
        <Loader />
      </Center>
    );
  }
  // the core answers as it is: 404 for a team deleted meanwhile, 403 until the session knows the new role
  if (error) {
    return (
      <Alert color="red" title={t('myTeams.loadError', { team: teamName })} maw={1100}>
        {error.message} {t('myTeams.refreshHint')}
        <br />
        <Anchor component={Link} to={`/orgs/${org}/my-teams`}>
          {t('myTeams.back')}
        </Anchor>
      </Alert>
    );
  }

  return (
    <Stack maw={1100} gap="xl">
      <Stack gap="xs">
        <Breadcrumbs>
          <Anchor component={Link} to={`/orgs/${org}/my-teams`}>
            {t('myTeams.title', { org })}
          </Anchor>
          <Text ff="monospace">{team.name}</Text>
        </Breadcrumbs>
        <Title order={2} ff="monospace">
          {team.name}
        </Title>
        <Text c="dimmed">{t('myTeams.hint')}</Text>
      </Stack>

      <MembersSection org={org} team={team} />
      <GivesSection team={team} />
    </Stack>
  );
}

// The members of the team, with Remove (the manager too: they lose the team, not the right to manage it) and the
// search of the people to add
function MembersSection({ org, team }: { org: string; team: UserGroup }) {
  const { t } = useTranslation();
  const { data: members, error: loadError } = useManagedTeamMembers(org, team.name);
  const addMember = useAddTeamMember(org, team.name);
  const removeMember = useRemoveTeamMember(org, team.name);
  const [removeTarget, setRemoveTarget] = useState<TeamMember | null>(null);

  function closeRemoveConfirm() {
    removeMember.reset();
    setRemoveTarget(null);
  }

  return (
    <Stack>
      <Title order={3}>{t('team.members.title', { count: members?.length ?? team.memberIds.length })}</Title>
      <CandidateSearch org={org} team={team.name} onAdd={(userId) => addMember.mutate(userId)} />
      {addMember.error && (
        <Alert color="red" title={t('common.failed')} withCloseButton onClose={() => addMember.reset()}>
          {addMember.error.message}
        </Alert>
      )}
      {loadError && (
        <Alert color="red" title={t('common.failed')}>
          {loadError.message}
        </Alert>
      )}

      {members && members.length === 0 && <Text c="dimmed">{t('team.members.empty')}</Text>}
      {members && members.length > 0 && (
        <Table withTableBorder>
          <Table.Tbody>
            {members.map((member) => (
              <Table.Tr key={member.id}>
                <Table.Td fw={500}>{personName(member)}</Table.Td>
                <Table.Td c="dimmed">{member.email}</Table.Td>
                <Table.Td>
                  <Group justify="flex-end">
                    <Button variant="subtle" size="xs" color="red" onClick={() => setRemoveTarget(member)}>
                      {t('common.remove')}
                    </Button>
                  </Group>
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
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
    </Stack>
  );
}

// The members of the org who are not in the team, found by a search (the core refuses an empty one: nothing is
// asked until something is typed). The people found are listed under the field, each with an Add button
function CandidateSearch({ org, team, onAdd }: { org: string; team: string; onAdd: (userId: string) => void }) {
  const { t } = useTranslation();
  const [search, setSearch] = useState('');
  const [debouncedSearch] = useDebouncedValue(search.trim(), 300);
  const { data: candidates, error } = useTeamCandidates(org, team, debouncedSearch);

  return (
    <Stack gap="xs">
      <TextInput
        placeholder={t('myTeams.searchPlaceholder')}
        value={search}
        onChange={(event) => setSearch(event.currentTarget.value)}
        maw={400}
      />
      {error && (
        <Alert color="red" title={t('common.failed')}>
          {error.message}
        </Alert>
      )}
      {debouncedSearch !== '' && candidates && candidates.items.length === 0 && (
        <Text c="dimmed">{t('myTeams.noCandidate')}</Text>
      )}
      {debouncedSearch !== '' && candidates && candidates.total > candidates.items.length && (
        <Text c="dimmed" size="sm">
          {t('myTeams.refineSearch', { shown: candidates.items.length, total: candidates.total })}
        </Text>
      )}
      {debouncedSearch !== '' && candidates && candidates.items.length > 0 && (
        <Table withTableBorder maw={600}>
          <Table.Tbody>
            {candidates.items.map((candidate) => (
              <Table.Tr key={candidate.id}>
                <Table.Td fw={500}>{personName(candidate)}</Table.Td>
                <Table.Td c="dimmed">{candidate.email}</Table.Td>
                <Table.Td>
                  <Group justify="flex-end">
                    <Button variant="subtle" size="xs" onClick={() => onAdd(candidate.id)}>
                      {t('myTeams.addMember')}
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

// What the team gives, read only: the products with their features and quota, and the catalog roles. The names are
// the ones of the catalogs (a manager cannot read the products of the org, so no display name)
function GivesSection({ team }: { team: UserGroup }) {
  const { t, i18n } = useTranslation();
  const numberFormat = new Intl.NumberFormat(i18n.language);

  return (
    <Stack>
      <Title order={3}>{t('myTeams.gives')}</Title>

      <Title order={4}>{t('team.products.title', { count: team.products.length })}</Title>
      {team.products.length === 0 ? (
        <Text c="dimmed">{t('team.products.empty')}</Text>
      ) : (
        <Table withTableBorder>
          <Table.Tbody>
            {team.products.map((given) => (
              <Table.Tr key={productKey(given.catalog, given.product)}>
                <Table.Td ff="monospace" fw={500}>
                  {productKey(given.catalog, given.product)}
                </Table.Td>
                <Table.Td>
                  {given.effectiveFeatures.map((feature) => (
                    <Badge key={feature} variant="light" mr={4} tt="none">
                      {feature}
                    </Badge>
                  ))}
                </Table.Td>
                <Table.Td ta="right">
                  {Object.entries(given.featureQuotas).map(([feature, quota]) => (
                    <Text key={feature} size="sm">
                      {t('team.products.featureQuota', {
                        feature,
                        quota: numberFormat.format(quota.quota),
                        cycle: t(`orgDetail.cycles.${quota.cycle}`),
                      })}
                    </Text>
                  ))}
                  {given.quota !== null && given.cycle !== null
                    ? t('team.products.quota', {
                        quota: numberFormat.format(given.quota),
                        cycle: t(`orgDetail.cycles.${given.cycle}`),
                      })
                    : Object.keys(given.featureQuotas).length === 0 && t('team.products.orgPoolOnly')}
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      )}

      <Title order={4}>{t('team.catalogRoles.title', { count: team.catalogRoles.length })}</Title>
      {team.catalogRoles.length === 0 ? (
        <Text c="dimmed">{t('team.catalogRoles.empty')}</Text>
      ) : (
        <Table withTableBorder>
          <Table.Tbody>
            {team.catalogRoles.map((given) => (
              <Table.Tr key={`${given.catalog}/${given.role}`}>
                <Table.Td ff="monospace" fz="sm">
                  resource_access.{given.catalog}: {given.role}
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      )}
    </Stack>
  );
}
