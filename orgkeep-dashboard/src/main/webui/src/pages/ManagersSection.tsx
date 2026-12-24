import { useState } from 'react';
import { Alert, Button, Group, Loader, Select, Stack, Table, Text, Title } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { useTranslation } from 'react-i18next';
import { useOrgMembers } from '../api/organisations';
import { type TeamMember, type UserGroup, useAddTeamManager, useRemoveTeamManager, useTeamManagers } from '../api/teams';
import ConfirmModal from '../components/ConfirmModal';
import { personName } from './personName';

interface ManagersSectionProps {
  org: string;
  team: UserGroup;
  // a job of the org runs: its actions are disabled
  locked: boolean;
}

// The managers of a team: members of the org who add people to the team and remove them, nothing else.
// Shown to the org admins and the realm owner, on the teams that can have managers (not admin and users: the
// caller of this component leaves them out, the core answers 409 there anyway).
export default function ManagersSection({ org, team, locked }: ManagersSectionProps) {
  const { t } = useTranslation();
  const addManager = useAddTeamManager(org, team.name);
  const removeManager = useRemoveTeamManager(org, team.name);
  const [removeTarget, setRemoveTarget] = useState<TeamMember | null>(null);
  const { data: managers, isPending, error: loadError } = useTeamManagers(org, team.name);

  function closeRemoveConfirm() {
    removeManager.reset();
    setRemoveTarget(null);
  }

  return (
    <Stack>
      <Group justify="space-between">
        <Title order={3}>{t('team.managers.title', { count: managers?.length ?? team.managerIds.length })}</Title>
        <ManagerPicker org={org} excludeIds={team.managerIds} onAdd={(userId) => addManager.mutate(userId)} disabled={locked} />
      </Group>
      <Text c="dimmed" size="sm">
        {t('team.managers.hint')}
      </Text>
      {addManager.error && (
        <Alert color="red" title={t('common.failed')} withCloseButton onClose={() => addManager.reset()}>
          {addManager.error.message}
        </Alert>
      )}

      {loadError && (
        <Alert color="red" title={t('common.failed')}>
          {loadError.message}
        </Alert>
      )}

      {isPending && <Loader size="sm" />}
      {managers && managers.length === 0 && <Text c="dimmed">{t('team.managers.empty')}</Text>}
      {managers && managers.length > 0 && (
        <Table withTableBorder>
          <Table.Tbody>
            {managers.map((manager) => (
              <Table.Tr key={manager.id}>
                <Table.Td fw={500}>{personName(manager)}</Table.Td>
                <Table.Td c="dimmed">{manager.email}</Table.Td>
                <Table.Td>
                  <Group justify="flex-end">
                    <Button variant="subtle" size="xs" color="red" disabled={locked} onClick={() => setRemoveTarget(manager)}>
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
        title={t('team.managers.removeTitle', { member: removeTarget ? personName(removeTarget) : '', team: team.name })}
        message={t('team.managers.removeMessage')}
        confirmLabel={t('common.remove')}
        pending={removeManager.isPending}
        error={removeManager.error}
        onConfirm={() => removeTarget && removeManager.mutate(removeTarget.id, { onSuccess: closeRemoveConfirm })}
        onClose={closeRemoveConfirm}
      />
    </Stack>
  );
}

// A searchable picker of a member of the org to name manager (?search=, 20 at most), the managers already named
// left out. A Select used as an action: it never keeps a value (same as the picker of the members of the team)
function ManagerPicker({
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
      placeholder={t('team.managers.add')}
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
