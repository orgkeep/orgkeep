import { useState } from 'react';
import { Alert, Center, Loader, Paper, Select, Stack, Switch, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { useInstalledLoginThemes, useLoginTheme, useUpdateLoginTheme } from '../../api/loginTheme';
import { useSetTwoFactorAllOrganisations, useTwoFactorRealmPolicy } from '../../api/twoFactor';
import ConfirmModal from '../../components/ConfirmModal';

// What the users see when they log in: the login theme, and the second factor imposed on all organisations.
export default function LoginTab() {
  return (
    <Stack>
      <LoginThemeSection />
      <TwoFactorAllSection />
    </Stack>
  );
}

// The login theme Keycloak shows on the login pages of the login client, for every user of every organisation:
// the realm owner's own branding (white label: nothing here reveals Orgkeep, only whatever theme they install and
// pick). A plain picklist of the themes installed on this Keycloak server, saved at once (no confirmation: changing
// the theme breaks nothing). Loaded on its own: the tab works without it.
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

// The second factor imposed on all the organisations of the realm (realm owner). The organisation by organisation
// settings are on the page of each organisation.
function TwoFactorAllSection() {
  const { t } = useTranslation();
  const { data: policy, isPending, error } = useTwoFactorRealmPolicy();
  const setAll = useSetTwoFactorAllOrganisations();
  // the value the realm owner is confirming, null when no confirmation is open
  const [target, setTarget] = useState<boolean | null>(null);

  function closeConfirm() {
    setAll.reset();
    setTarget(null);
  }

  function confirm() {
    if (target !== null) {
      setAll.mutate(target, { onSuccess: closeConfirm });
    }
  }

  return (
    <Paper withBorder p="md">
      <Stack gap="xs">
        <Text fw={600}>{t('twoFactorPage.title')}</Text>
        {isPending && (
          <Center py="md">
            <Loader />
          </Center>
        )}
        {error && (
          <Alert color="red" title={t('twoFactorPage.loadError')}>
            {error.message}
          </Alert>
        )}
        {policy && (
          <Switch
            label={t('twoFactorPage.all.label')}
            description={t('twoFactorPage.all.description')}
            checked={policy.allOrganisations}
            onChange={(event) => setTarget(event.currentTarget.checked)}
          />
        )}
      </Stack>

      <ConfirmModal
        opened={target !== null}
        title={t(target ? 'twoFactorPage.all.onTitle' : 'twoFactorPage.all.offTitle')}
        // the core answers 409 with the name of a busy organisation: the message says to repeat
        message={t(target ? 'twoFactorPage.all.onMessage' : 'twoFactorPage.all.offMessage')}
        confirmLabel={t('twoFactor.confirm')}
        confirmColor="orange"
        pending={setAll.isPending}
        error={setAll.error}
        onConfirm={confirm}
        onClose={closeConfirm}
      />
    </Paper>
  );
}
