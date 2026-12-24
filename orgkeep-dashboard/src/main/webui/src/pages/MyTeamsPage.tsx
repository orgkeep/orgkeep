import { Alert, Anchor, Stack, Table, Text, Title } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { Link, useParams } from 'react-router';
import type { CurrentUser } from '../api/currentUser';
import { managedTeams } from '../auth/roles';

// The teams the user manages in an org, from the roles of the session (no call to the core): each one links to
// its page. The core checks the role again on every call.
export default function MyTeamsPage({ user }: { user: CurrentUser }) {
  const { t } = useTranslation();
  const org = useParams().org!;
  const teams = managedTeams(user, org);

  return (
    <Stack maw={1100}>
      <Title order={2}>{t('myTeams.title', { org })}</Title>
      <Text c="dimmed">{t('myTeams.subtitle')}</Text>
      {teams.length === 0 ? (
        <Alert color="red">{t('myTeams.none')}</Alert>
      ) : (
        <Table highlightOnHover withTableBorder>
          <Table.Tbody>
            {teams.map((team) => (
              <Table.Tr key={team}>
                <Table.Td>
                  <Anchor component={Link} to={`/orgs/${org}/my-teams/${team}`} ff="monospace" fw={500}>
                    {team}
                  </Anchor>
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      )}
      <Text c="dimmed" size="sm">
        {t('myTeams.refreshHint')}
      </Text>
    </Stack>
  );
}
