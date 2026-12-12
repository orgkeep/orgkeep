import { Alert, Code, Group, Paper, Stack, TagsInput, Text } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useTranslation } from 'react-i18next';
import {
  type OrgkeepApiClient,
  type UpdateOrgkeepApiClientRequest,
  useOrgkeepApiClient,
  useUpdateOrgkeepApiClient,
} from '../../api/loginClient';
import CopyValue from '../../components/CopyValue';
import FormFooter from '../../components/FormFooter';

// The client orgkeep-api, for an integrator who builds its own screens on the API of Orgkeep instead of this
// dashboard: its client ID, and the URIs of those screens.
export default function OrgkeepApiTab() {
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
          description={t('loginClient.orgkeepApi.redirectUrisDescription')}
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

        <FormFooter
          error={update.error}
          isSuccess={update.isSuccess}
          isPending={update.isPending}
          isDirty={form.isDirty()}
          onCancel={form.reset}
          savedMessage={t('loginClient.settings.saved')}
        />
      </Stack>
    </form>
  );
}
