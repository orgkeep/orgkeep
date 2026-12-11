import { useState } from 'react';
import { Alert, Loader, Paper, Stack, Switch, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { useCurrentUser } from '../api/currentUser';
import { useSetTwoFactorEnforced, useSetTwoFactorRequired, useTwoFactorPolicy } from '../api/twoFactor';
import { isRealmOwner } from '../auth/roles';
import ConfirmModal from './ConfirmModal';

// Which switch the user is changing, and to which value (the confirmation is open while it is set)
interface Change {
  switchName: 'required' | 'enforced';
  value: boolean;
}

// The second factor required by an organisation: the switch of the org admin ("required") and, for the realm
// owner only, the one that imposes it ("enforced"). Only presentation: the core decides who may do what (403, 409).
// `locked`: a disable / enable job runs on the org, the switches are disabled (the core would answer 409).
export default function TwoFactorSection({ org, locked = false }: { org: string; locked?: boolean }) {
  const { t } = useTranslation();
  const { data: user } = useCurrentUser();
  const { data: policy, isPending, error } = useTwoFactorPolicy(org);
  const setRequired = useSetTwoFactorRequired(org);
  const setEnforced = useSetTwoFactorEnforced(org);
  const [change, setChange] = useState<Change | null>(null);

  if (isPending) {
    return <Loader size="sm" />;
  }
  if (error) {
    return (
      <Alert color="red" title={t('twoFactor.loadError', { org })}>
        {error.message}
      </Alert>
    );
  }

  const realmOwner = user !== undefined && isRealmOwner(user);
  const mutation = change?.switchName === 'enforced' ? setEnforced : setRequired;

  function closeConfirm() {
    mutation.reset();
    setChange(null);
  }

  function confirm() {
    if (change) {
      mutation.mutate(change.value, { onSuccess: closeConfirm });
    }
  }

  // Nobody can turn the requirement off while it is imposed (the core answers 409 to everyone): the realm owner
  // lifts the imposition first
  const requiredLocked = policy.enforced;
  // The realm owner cannot lift the imposition of one org while it is imposed on all of them
  const enforcedLocked = policy.allOrganisations;

  return (
    <Paper withBorder p="sm">
      <Stack gap="sm">
        <Switch
          label={t('twoFactor.required.label')}
          description={
            requiredLocked
              ? t(realmOwner ? 'twoFactor.required.imposed' : 'twoFactor.required.locked')
              : t('twoFactor.required.description')
          }
          checked={policy.required}
          disabled={requiredLocked || locked}
          onChange={(event) => setChange({ switchName: 'required', value: event.currentTarget.checked })}
        />
        {realmOwner && (
          <Switch
            label={t('twoFactor.enforced.label')}
            description={enforcedLocked ? t('twoFactor.enforced.lockedByAll') : t('twoFactor.enforced.description')}
            checked={policy.enforced}
            disabled={enforcedLocked || locked}
            onChange={(event) => setChange({ switchName: 'enforced', value: event.currentTarget.checked })}
          />
        )}
        {policy.required && <Text size="sm" c="dimmed">{t('twoFactor.enrolmentHint')}</Text>}
      </Stack>

      <ConfirmModal
        opened={change !== null}
        title={t(`twoFactor.${change?.switchName ?? 'required'}.${change?.value ? 'onTitle' : 'offTitle'}`)}
        message={t(`twoFactor.${change?.switchName ?? 'required'}.${change?.value ? 'onMessage' : 'offMessage'}`)}
        confirmLabel={t('twoFactor.confirm')}
        confirmColor="orange"
        pending={mutation.isPending}
        error={mutation.error}
        onConfirm={confirm}
        onClose={closeConfirm}
      />
    </Paper>
  );
}
