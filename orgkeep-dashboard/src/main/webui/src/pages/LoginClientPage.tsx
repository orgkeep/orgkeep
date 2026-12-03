import { useState } from 'react';
import {
  Alert,
  Anchor,
  Button,
  Center,
  Code,
  Group,
  Loader,
  MultiSelect,
  Paper,
  Select,
  Stack,
  Switch,
  Table,
  TagsInput,
  Text,
  TextInput,
  Title,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { useDisclosure } from '@mantine/hooks';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';
import { useExposedAttributes, useUpdateExposedAttributes } from '../api/attributes';
import { useCatalogs } from '../api/catalogs';
import {
  type LoginClient,
  type OrgkeepApiClient,
  type UpdateLoginClientRequest,
  type UpdateOrgkeepApiClientRequest,
  useLoginClient,
  useOrgkeepApiClient,
  useServiceAccountDefaults,
  useUpdateLoginClient,
  useUpdateServiceAccountDefaults,
  useUpdateOrgkeepApiClient,
} from '../api/loginClient';
import { useInstalledLoginThemes, useLoginTheme, useUpdateLoginTheme } from '../api/loginTheme';
import ConfirmModal from '../components/ConfirmModal';
import CopyValue from '../components/CopyValue';

// The login client of the realm (realm owner): what the developers of the realm owner put in their applications,
// and the URIs Keycloak accepts for them. Without a redirect URI, nobody can log in through it.
export default function LoginClientPage() {
  const { t } = useTranslation();
  const { data: client, isPending, error } = useLoginClient();

  if (isPending) {
    return (
      <Center py="xl">
        <Loader />
      </Center>
    );
  }
  if (error) {
    return (
      <Alert color="red" title={t('loginClient.loadError')} maw={1100}>
        {error.message}
      </Alert>
    );
  }

  return (
    <Stack maw={1100}>
      <div>
        <Title order={2}>{t('loginClient.title')}</Title>
        <Text c="dimmed">{t('loginClient.subtitle')}</Text>
      </div>
      <ConnectionDetails client={client} />
      <SettingsForm client={client} />
      <LightweightTokensSection client={client} />
      <AttributesSection />
      <LoginThemeSection />
      <ServiceAccountDefaultsSection />
      <OrgkeepApiClientSection />
    </Stack>
  );
}

// Read only: the values a developer copies into the configuration of an application
function ConnectionDetails({ client }: { client: LoginClient }) {
  const { t } = useTranslation();
  const rows = [
    { label: t('loginClient.details.clientId'), value: client.clientId },
    { label: t('loginClient.details.issuer'), value: client.issuer },
    { label: t('loginClient.details.discovery'), value: `${client.issuer}/.well-known/openid-configuration` },
  ];

  return (
    <Paper withBorder p="md">
      <Stack gap="xs">
        <Text fw={600}>{t('loginClient.details.title')}</Text>
        <Text size="sm" c="dimmed">
          {t('loginClient.details.flow')}
        </Text>
        <Table>
          <Table.Tbody>
            {rows.map((row) => (
              <Table.Tr key={row.label}>
                <Table.Td w={180}>
                  <Text size="sm" c="dimmed">
                    {row.label}
                  </Text>
                </Table.Td>
                <Table.Td>
                  <Group gap="xs" wrap="nowrap">
                    <Code>{row.value}</Code>
                    <CopyValue value={row.value} />
                  </Group>
                </Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
        {client.consoleUrl && (
          <Text size="sm" c="dimmed">
            {t('loginClient.details.console')}{' '}
            {/* a new tab: the console has its own login, with the same account */}
            <Anchor href={client.consoleUrl} target="_blank" rel="noopener noreferrer">
              {t('loginClient.details.consoleLink')}
            </Anchor>
          </Text>
        )}
      </Stack>
    </Paper>
  );
}

// The client orgkeep-api, for an integrator who builds its own screens on the API of Orgkeep instead of this
// dashboard: its client ID, and the URIs of those screens. Loaded on its own: the page works without it.
function OrgkeepApiClientSection() {
  const { t } = useTranslation();
  const { data: apiClient, error } = useOrgkeepApiClient();

  return (
    <Paper withBorder p="md">
      <Stack gap="xs">
        <Text fw={600}>{t('loginClient.orgkeepApi.title')}</Text>
        <Text size="sm" c="dimmed">
          {t('loginClient.orgkeepApi.description')}
        </Text>
        {error && (
          <Alert color="red" title={t('loginClient.orgkeepApi.loadError')}>
            {error.message}
          </Alert>
        )}
        {apiClient && (
          <>
            <Group gap="xs" wrap="nowrap">
              <Text size="sm" c="dimmed">
                {t('loginClient.details.clientId')}
              </Text>
              <Code>{apiClient.clientId}</Code>
              <CopyValue value={apiClient.clientId} />
            </Group>
            {/* key: the form reads its initial values once */}
            <OrgkeepApiClientForm key={apiClient.clientId} apiClient={apiClient} />
          </>
        )}
      </Stack>
    </Paper>
  );
}

function toApiClientValues(apiClient: OrgkeepApiClient): UpdateOrgkeepApiClientRequest {
  return {
    redirectUris: apiClient.redirectUris,
    postLogoutRedirectUris: apiClient.postLogoutRedirectUris,
    webOrigins: apiClient.webOrigins,
  };
}

// The same three lists as the login client, with the same rules (checked by the core, its message shown as is)
function OrgkeepApiClientForm({ apiClient }: { apiClient: OrgkeepApiClient }) {
  const { t } = useTranslation();
  const update = useUpdateOrgkeepApiClient();
  const form = useForm<UpdateOrgkeepApiClientRequest>({ initialValues: toApiClientValues(apiClient) });

  const submit = form.onSubmit((values) =>
    update.mutate(values, {
      onSuccess: (saved) => {
        form.setValues(toApiClientValues(saved));
        form.resetDirty(toApiClientValues(saved));
      },
    }),
  );

  return (
    <form onSubmit={submit}>
      <Stack>
        <TagsInput
          label={t('loginClient.settings.redirectUris')}
          description={t('loginClient.settings.redirectUrisDescription')}
          placeholder="https://admin.example.com/*"
          {...form.getInputProps('redirectUris')}
        />
        <TagsInput
          label={t('loginClient.settings.postLogoutRedirectUris')}
          description={t('loginClient.settings.postLogoutRedirectUrisDescription')}
          placeholder="https://admin.example.com/"
          {...form.getInputProps('postLogoutRedirectUris')}
        />
        <TagsInput
          label={t('loginClient.settings.webOrigins')}
          description={t('loginClient.settings.webOriginsDescription')}
          placeholder="+"
          {...form.getInputProps('webOrigins')}
        />

        {update.error && (
          <Alert color="red" title={t('common.failed')}>
            {update.error.message}
          </Alert>
        )}
        {update.isSuccess && !form.isDirty() && <Alert color="green">{t('loginClient.settings.saved')}</Alert>}

        <Group justify="flex-end">
          <Button variant="default" onClick={form.reset} disabled={!form.isDirty()}>
            {t('common.cancel')}
          </Button>
          <Button type="submit" loading={update.isPending} disabled={!form.isDirty()}>
            {t('common.save')}
          </Button>
        </Group>
      </Stack>
    </form>
  );
}

// The lightweight tokens: a switch saved on its own, with a confirmation when it is turned on.
// Turned on, every API of the realm owner receives lightweight tokens at once: each must introspect them first.
// Turned off, nothing breaks: an API that introspects works with full tokens too.
function LightweightTokensSection({ client }: { client: LoginClient }) {
  const { t } = useTranslation();
  const update = useUpdateLoginClient();
  const [confirmOpened, { open: openConfirm, close: closeConfirm }] = useDisclosure();

  // only the switch changes: the rest is sent as the core has it, not as the form below may have it (unsaved)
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

// The login theme Keycloak shows on the login pages of the login client, for every user of every organisation:
// the realm owner's own branding (white label: nothing here reveals Orgkeep, only whatever theme they install and
// pick). A plain picklist of the themes installed on this Keycloak server, saved at once (no confirmation: changing
// the theme breaks nothing). Loaded on its own: the page works without it.
function LoginThemeSection() {
  const { t } = useTranslation();
  const { data: installed, error: installedError } = useInstalledLoginThemes();
  const { data: loginTheme, error } = useLoginTheme();
  const update = useUpdateLoginTheme();

  const options = (installed ?? []).map((name) => ({ value: name, label: name }));
  // a theme set outside the installed list (manually, or no longer installed) still shows as itself instead of
  // falling back to the placeholder
  if (loginTheme?.theme && !options.some((option) => option.value === loginTheme.theme)) {
    options.push({ value: loginTheme.theme, label: loginTheme.theme });
  }

  return (
    <Paper withBorder p="md">
      <Stack gap="xs">
        <Text fw={600}>{t('loginClient.theme.title')}</Text>
        <Text size="sm" c="dimmed">
          {t('loginClient.theme.description')}
        </Text>
        {installedError && (
          <Alert color="red" title={t('loginClient.theme.installedLoadError')}>
            {installedError.message}
          </Alert>
        )}
        {error && (
          <Alert color="red" title={t('loginClient.theme.loadError')}>
            {error.message}
          </Alert>
        )}
        {loginTheme && (
          <Select
            label={t('loginClient.theme.select')}
            placeholder={t('loginClient.theme.default')}
            data={options}
            value={loginTheme.theme}
            disabled={update.isPending}
            allowDeselect={false}
            onChange={(value) => value && update.mutate({ theme: value })}
          />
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

// The default mode of the service accounts created afterwards: a switch saved on its own, like the one above.
// It never changes the existing service accounts: each one is switched on its own page (/organisations/:org/service-accounts/:sa).
// Loaded on its own: the page works without it.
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

// The values of the form: without lightweightTokens, saved on its own by LightweightTokensSection (left out of
// the request, the core keeps the mode). homeUrl is never left out: an empty field removes it (sent as "")
function toValues(client: LoginClient): UpdateLoginClientRequest {
  return {
    redirectUris: client.redirectUris,
    postLogoutRedirectUris: client.postLogoutRedirectUris,
    webOrigins: client.webOrigins,
    defaultCatalogs: client.defaultCatalogs,
    homeUrl: client.homeUrl ?? '',
  };
}

// The settings the realm owner changes: the URIs of their applications and the default catalogs.
// The core checks the URIs (https, wildcard only at the end): its message is shown as is.
function SettingsForm({ client }: { client: LoginClient }) {
  const { t } = useTranslation();
  const catalogs = useCatalogs();
  const update = useUpdateLoginClient();

  // the form starts from the client read from the core; the client is then only read again after a save
  const form = useForm<UpdateLoginClientRequest>({ initialValues: toValues(client) });

  const submit = form.onSubmit((values) =>
    update.mutate(values, {
      // the client as saved (Keycloak may reorder the URIs) becomes the new reference: the form is no longer
      // "dirty", Cancel and Save are disabled until the next change
      onSuccess: (saved) => {
        form.setValues(toValues(saved));
        form.resetDirty(toValues(saved));
      },
    }),
  );

  return (
    <Paper withBorder p="md">
      <form onSubmit={submit}>
        <Stack>
          <Text fw={600}>{t('loginClient.settings.title')}</Text>
          {form.values.redirectUris.length === 0 && (
            <Alert color="yellow">{t('loginClient.settings.noRedirectUri')}</Alert>
          )}
          <TagsInput
            label={t('loginClient.settings.redirectUris')}
            description={t('loginClient.settings.redirectUrisDescription')}
            placeholder="https://app.example.com/*"
            {...form.getInputProps('redirectUris')}
          />
          <TagsInput
            label={t('loginClient.settings.postLogoutRedirectUris')}
            description={t('loginClient.settings.postLogoutRedirectUrisDescription')}
            placeholder="https://app.example.com/"
            {...form.getInputProps('postLogoutRedirectUris')}
          />
          <TagsInput
            label={t('loginClient.settings.webOrigins')}
            description={t('loginClient.settings.webOriginsDescription')}
            placeholder="+"
            {...form.getInputProps('webOrigins')}
          />
          <MultiSelect
            label={t('loginClient.settings.defaultCatalogs')}
            description={t('loginClient.settings.defaultCatalogsDescription')}
            data={(catalogs.data ?? []).map((catalog) => ({
              value: catalog.name,
              label: catalog.displayName ? `${catalog.displayName} (${catalog.name})` : catalog.name,
            }))}
            {...form.getInputProps('defaultCatalogs')}
          />
          <TextInput
            label={t('loginClient.settings.homeUrl')}
            description={t('loginClient.settings.homeUrlDescription')}
            placeholder="https://app.example.com/"
            {...form.getInputProps('homeUrl')}
          />

          {update.error && (
            <Alert color="red" title={t('common.failed')}>
              {update.error.message}
            </Alert>
          )}
          {update.isSuccess && !form.isDirty() && <Alert color="green">{t('loginClient.settings.saved')}</Alert>}

          <Group justify="flex-end">
            <Button variant="default" onClick={form.reset} disabled={!form.isDirty()}>
              {t('common.cancel')}
            </Button>
            <Button type="submit" loading={update.isPending} disabled={!form.isDirty()}>
              {t('common.save')}
            </Button>
          </Group>
        </Stack>
      </form>
    </Paper>
  );
}
