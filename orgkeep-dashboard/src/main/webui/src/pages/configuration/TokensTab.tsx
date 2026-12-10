import { useState } from 'react';
import { Alert, Anchor, Button, Center, Code, Group, Loader, Paper, Stack, Switch, Table, Text, TextInput } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';
import { useExposedAttributes, useUpdateExposedAttributes } from '../../api/attributes';
import {
  type LoginClient,
  useLoginClient,
  useServiceAccountDefaults,
  useUpdateLoginClient,
  useUpdateServiceAccountDefaults,
} from '../../api/loginClient';
import ConfirmModal from '../../components/ConfirmModal';
import { toValues } from './loginClientValues';

// What the tokens carry: lightweight or full tokens, the default for service accounts, the exposed attributes.
// Each section loads its own data and shows its own error.
export default function TokensTab() {
  const { t } = useTranslation();
  // the same cache entry as the Applications tab: no second request when both were opened
  const { data: client, isPending, error } = useLoginClient();

  return (
    <Stack>
      {isPending && (
        <Center py="xl">
          <Loader />
        </Center>
      )}
      {error && (
        <Alert color="red" title={t('loginClient.loadError')}>
          {error.message}
        </Alert>
      )}
      {client && <LightweightTokensSection client={client} />}
      <ServiceAccountDefaultsSection />
      <AttributesSection />
    </Stack>
  );
}

// The lightweight tokens: a switch saved on its own, with a confirmation when it is turned on.
// Turned on, every API of the realm owner receives lightweight tokens at once: each must introspect them first.
// Turned off, nothing breaks: an API that introspects works with full tokens too.
function LightweightTokensSection({ client }: { client: LoginClient }) {
  const { t } = useTranslation();
  const update = useUpdateLoginClient();
  const [confirmOpened, { open: openConfirm, close: closeConfirm }] = useDisclosure();

  // only the switch changes: the rest is sent as the core has it, not as the form of the Applications tab may have it (unsaved)
  function save(lightweightTokens: boolean, onSuccess?: () => void) {
    update.mutate({ ...toValues(client), lightweightTokens }, { onSuccess });
  }

  function closeConfirmModal() {
    update.reset();
    closeConfirm();
  }

  return (
    <Paper withBorder p="md">
      <Stack gap="xs">
        <Group justify="space-between">
          <Text fw={600}>{t('loginClient.lightweight.title')}</Text>
          <Switch
            checked={client.lightweightTokens}
            disabled={update.isPending}
            label={client.lightweightTokens ? t('loginClient.lightweight.on') : t('loginClient.lightweight.off')}
            // on: confirm first; off: saved at once
            onChange={(event) => (event.currentTarget.checked ? openConfirm() : save(false))}
          />
        </Group>
        <Text size="sm" c="dimmed">
          {t('loginClient.lightweight.description')}
        </Text>
        <Text size="sm" c="dimmed">
          {t('loginClient.lightweight.introspection')}{' '}
          <Anchor component={Link} to="/catalogs">
            {t('loginClient.lightweight.catalogsLink')}
          </Anchor>
        </Text>
        {client.lightweightTokens && (
          <Text size="sm" c="dimmed">
            {t('loginClient.lightweight.marker')} <Code>"lightweight": true</Code>
          </Text>
        )}
        {update.error && !confirmOpened && (
          <Alert color="red" title={t('common.failed')}>
            {update.error.message}
          </Alert>
        )}
      </Stack>

      <ConfirmModal
        opened={confirmOpened}
        title={t('loginClient.lightweight.confirm.title')}
        message={t('loginClient.lightweight.confirm.message')}
        confirmLabel={t('loginClient.lightweight.confirm.button')}
        confirmColor="orange"
        pending={update.isPending}
        error={update.error}
        onConfirm={() => save(true, closeConfirm)}
        onClose={closeConfirmModal}
      />
    </Paper>
  );
}

// The default mode of the service accounts created afterwards: a switch saved on its own, like the one above.
// It never changes the existing service accounts: each one is switched on its own page (/organisations/:org/service-accounts/:sa).
// Loaded on its own: the tab works without it.
function ServiceAccountDefaultsSection() {
  const { t } = useTranslation();
  const { data: defaults, error } = useServiceAccountDefaults();
  const update = useUpdateServiceAccountDefaults();

  return (
    <Paper withBorder p="md">
      <Stack gap="xs">
        <Group justify="space-between">
          <Text fw={600}>{t('loginClient.serviceAccounts.title')}</Text>
          {defaults && (
            <Switch
              checked={defaults.lightweightTokens}
              disabled={update.isPending}
              label={t('loginClient.serviceAccounts.switch')}
              // no confirmation: no existing service account changes, only the ones created afterwards
              onChange={(event) => update.mutate({ lightweightTokens: event.currentTarget.checked })}
            />
          )}
        </Group>
        <Text size="sm" c="dimmed">
          {t('loginClient.serviceAccounts.description')}
        </Text>
        {error && (
          <Alert color="red" title={t('loginClient.serviceAccounts.loadError')}>
            {error.message}
          </Alert>
        )}
        {update.error && (
          <Alert color="red" title={t('common.failed')}>
            {update.error.message}
          </Alert>
        )}
      </Stack>
    </Paper>
  );
}

// The integrator attribute keys exposed, realm-wide, in the tokens of every organisation's members and service
// accounts (claim "org.<key>"). Each switch removes its key at once (no per-key endpoint: the core replaces the
// whole set); adding a key sends the current set plus the new one. Up to 10 keys, checked by the core.
function AttributesSection() {
  const { t } = useTranslation();
  const { data: exposed, error } = useExposedAttributes();
  const update = useUpdateExposedAttributes();
  const [newKey, setNewKey] = useState('');
  // the key waiting for confirmation before it stops being exposed, null = no confirmation open
  const [keyToRemove, setKeyToRemove] = useState<string | null>(null);

  const keys = exposed?.keys ?? [];

  function removeKey(key: string) {
    update.mutate(keys.filter((k) => k !== key), { onSuccess: () => setKeyToRemove(null) });
  }

  function closeConfirmModal() {
    update.reset();
    setKeyToRemove(null);
  }

  function addKey() {
    const key = newKey.trim();
    if (key === '' || keys.includes(key)) {
      return;
    }
    update.mutate([...keys, key], { onSuccess: () => setNewKey('') });
  }

  return (
    <Paper withBorder p="md">
      <Stack gap="xs">
        <Text fw={600}>{t('loginClient.attributes.title')}</Text>
        <Text size="sm" c="dimmed">
          {t('loginClient.attributes.description')}
        </Text>

        {error && (
          <Alert color="red" title={t('loginClient.attributes.loadError')}>
            {error.message}
          </Alert>
        )}

        {exposed && keys.length === 0 && <Text c="dimmed">{t('loginClient.attributes.empty')}</Text>}

        {exposed && keys.length > 0 && (
          <Table>
            <Table.Tbody>
              {keys.map((key) => (
                <Table.Tr key={key}>
                  <Table.Td ff="monospace">{key}</Table.Td>
                  <Table.Td c="dimmed">
                    <Code>org.{key}</Code>
                  </Table.Td>
                  <Table.Td>
                    <Group justify="flex-end">
                      <Switch
                        checked
                        disabled={update.isPending}
                        aria-label={t('loginClient.attributes.remove', { key })}
                        // removing a key changes every organisation's tokens at once, and cannot be undone here:
                        // confirm first. Adding a key stays immediate (nothing to lose)
                        onChange={() => setKeyToRemove(key)}
                      />
                    </Group>
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        )}

        <Group align="flex-end">
          <TextInput
            label={t('loginClient.attributes.addLabel')}
            placeholder={t('loginClient.attributes.addPlaceholder')}
            value={newKey}
            onChange={(event) => setNewKey(event.currentTarget.value)}
            w={240}
          />
          <Button variant="default" disabled={update.isPending || newKey.trim() === ''} onClick={addKey}>
            {t('loginClient.attributes.addButton')}
          </Button>
        </Group>

        {update.error && !keyToRemove && (
          <Alert color="red" title={t('common.failed')}>
            {update.error.message}
          </Alert>
        )}
      </Stack>

      <ConfirmModal
        opened={keyToRemove !== null}
        title={t('loginClient.attributes.confirm.title', { key: keyToRemove ?? '' })}
        message={t('loginClient.attributes.confirm.message')}
        confirmLabel={t('loginClient.attributes.confirm.button')}
        confirmColor="red"
        pending={update.isPending}
        error={update.error}
        onConfirm={() => keyToRemove && removeKey(keyToRemove)}
        onClose={closeConfirmModal}
      />
    </Paper>
  );
}
