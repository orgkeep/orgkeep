import { useState } from 'react';
import { Alert, Center, Loader, Paper, Stack, Switch, Title } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { useSetTwoFactorAllOrganisations, useTwoFactorRealmPolicy } from '../api/twoFactor';
import ConfirmModal from '../components/ConfirmModal';

// The second factor imposed on all the organisations of the realm (realm owner). The organisation by organisation
// settings are on the page of each organisation.
export default function TwoFactorPage() {
  const { t } = useTranslation();
  const { data: policy, isPending, error } = useTwoFactorRealmPolicy();
  const setAll = useSetTwoFactorAllOrganisations();
  // the value the realm owner is confirming, null when no confirmation is open
  const [target, setTarget] = useState<boolean | null>(null);

  if (isPending) {
    return (
      <Center py="xl">
        <Loader />
      </Center>
    );
  }
  if (error) {
    return (
      <Alert color="red" title={t('twoFactorPage.loadError')} maw={1100}>
        {error.message}
      </Alert>
    );
  }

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
    <Stack maw={1100}>
      <Title order={2}>{t('twoFactorPage.title')}</Title>
      <Paper withBorder p="sm">
        <Switch
          label={t('twoFactorPage.all.label')}
          description={t('twoFactorPage.all.description')}
          checked={policy.allOrganisations}
          onChange={(event) => setTarget(event.currentTarget.checked)}
        />
      </Paper>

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
    </Stack>
  );
}
