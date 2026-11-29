import { Badge, Group, Stack, Table, Text, Title } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { useExposedOrgAttributes } from '../api/attributes';
import type { CurrentUser } from '../api/currentUser';
import { administeredOrgs } from '../auth/roles';

export default function HomePage({ user }: { user: CurrentUser }) {
  const { t } = useTranslation();

  return (
    <Stack>
      {/* {{name}} in the JSON file is replaced by the value given here */}
      <Title order={2}>{t('home.welcome', { name: user.fullName ?? user.username })}</Title>

      <Text fw={500}>{t('home.realmRoles')}</Text>
      <Group gap="xs">
        {user.realmRoles.map((role) => (
          <Badge key={role} variant="light">
            {role}
          </Badge>
        ))}
      </Group>

      <Text fw={500}>{t('home.organisations')}</Text>
      {Object.keys(user.orgRoles).length === 0 && <Text c="dimmed">{t('home.none')}</Text>}
      {Object.entries(user.orgRoles).map(([org, roles]) => (
        <Group key={org} gap="xs">
          <Text>{org}</Text>
          {roles.map((role) => (
            <Badge key={role} variant="outline">
              {role}
            </Badge>
          ))}
        </Group>
      ))}

      {administeredOrgs(user).map((org) => (
        <OrgAttributesSection key={org} org={org} />
      ))}
    </Stack>
  );
}

// The integrator attributes exposed in the tokens, read only, for an organisation this user administers. Never
// changed here: only the realm owner sets them (OrganisationPage). Hidden when the organisation has none exposed.
function OrgAttributesSection({ org }: { org: string }) {
  const { t } = useTranslation();
  const { data: attributes } = useExposedOrgAttributes(org);

  if (!attributes || attributes.length === 0) {
    return null;
  }

  return (
    <Stack gap="xs">
      <Text fw={500}>{t('home.attributes.title', { org })}</Text>
      <Table.ScrollContainer minWidth={320}>
        <Table withTableBorder maw={480}>
          <Table.Tbody>
            {attributes.map((attribute) => (
              <Table.Tr key={attribute.key}>
                <Table.Td ff="monospace">{attribute.key}</Table.Td>
                <Table.Td>{attribute.value}</Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
      </Table.ScrollContainer>
    </Stack>
  );
}
