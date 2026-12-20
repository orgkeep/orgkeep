import { useEffect, useState } from 'react';
import { Alert, Button, Code, Group, Loader, Modal, Paper, Stack, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import {
  type RealignedGroup,
  type RealignReport,
  type RealignWarning,
  type RoleRef,
  useRealignOrganisation,
} from '../api/organisations';

interface RealignTeamsModalProps {
  org: string;
  opened: boolean;
  onClose: () => void;
}

// A role as `client / role`, or `role (realm)` for a realm role (no client)
function roleLabel(role: RoleRef, realmLabel: string): string {
  return role.client === null ? `${role.role} (${realmLabel})` : `${role.client} / ${role.role}`;
}

// Realm owner only. Opens with a dry run (nothing is written) and shows what a realign would change; "Apply" runs
// the real one and shows what was changed. The core holds the rules: this only displays its report.
export default function RealignTeamsModal({ org, opened, onClose }: RealignTeamsModalProps) {
  const { t } = useTranslation();
  const realign = useRealignOrganisation(org);
  const { mutate, reset } = realign;
  // The dry run is kept apart from the mutation: a failed apply (409) resets the mutation's data, and the realm owner
  // must still see what "Apply" would do, to retry it.
  const [preview, setPreview] = useState<RealignReport | null>(null);

  function runDryRun() {
    mutate({ dryRun: true }, { onSuccess: setPreview });
  }

  // The dry run starts each time the modal opens. It repeats the body of runDryRun on purpose: the effect must only
  // depend on `opened` and the stable `mutate` (exhaustive-deps), and runDryRun is a new function at each render.
  useEffect(() => {
    if (opened) {
      mutate({ dryRun: true }, { onSuccess: setPreview });
    }
  }, [opened, mutate]);

  function close() {
    reset();
    setPreview(null);
    onClose();
  }

  // the applied report once the apply succeeded, the dry run before
  const applied = realign.data?.applied === true ? realign.data : null;
  const report = applied ?? preview;
  const nothingToChange = report !== null && report.groups.length === 0;
  const canApply = applied === null && report !== null && report.groups.length > 0;
  // a dry run that failed: no report to show, the only way out is to try again
  const dryRunFailed = realign.isError && preview === null;

  return (
    <Modal opened={opened} onClose={close} title={t('realign.title', { org })} size="lg">
      <Stack>
        {report === null && !realign.isError && (
          <Group justify="center" py="md">
            <Loader size="sm" />
            <Text c="dimmed">{t('realign.loading')}</Text>
          </Group>
        )}

        {report !== null && nothingToChange && applied === null && <Text>{t('realign.aligned')}</Text>}
        {applied !== null && (
          <Alert color="green">{applied.groups.length === 0 ? t('realign.aligned') : t('realign.applied')}</Alert>
        )}

        {report !== null && !nothingToChange && (
          <>
            {applied === null && (
              <Text size="sm" c="dimmed">
                {t('realign.explanation')}
              </Text>
            )}
            {report.groups.map((group) => (
              <GroupChanges key={group.path} group={group} applied={applied !== null} />
            ))}
          </>
        )}

        {report !== null && report.warnings.length > 0 && (
          <Stack gap="xs">
            <Text fw={500}>{t('realign.warnings')}</Text>
            {report.warnings.map((warning) => (
              <Warning key={`${warning.path}-${warning.code}-${warning.role?.client ?? ''}-${warning.role?.role ?? ''}`} warning={warning} />
            ))}
          </Stack>
        )}

        {realign.error && (
          <Alert color="red" title={t('common.failed')}>
            {realign.error.message}
          </Alert>
        )}

        <Group justify="flex-end">
          {dryRunFailed && (
            <Button variant="default" onClick={runDryRun}>
              {t('realign.retry')}
            </Button>
          )}
          <Button variant="default" onClick={close}>
            {t('realign.close')}
          </Button>
          {canApply && (
            <Button loading={realign.isPending} onClick={() => mutate({ dryRun: false })}>
              {t('realign.apply')}
            </Button>
          )}
        </Group>
      </Stack>
    </Modal>
  );
}

// One group of the report: its path, then only the lists that are not empty. `applied` words the headings in the
// past tense ("Roles granted") instead of the future ("Roles to grant").
function GroupChanges({ group, applied }: { group: RealignedGroup; applied: boolean }) {
  const { t } = useTranslation();
  const realmLabel = t('realign.realmRole');
  const prefix = applied ? 'realign.done' : 'realign.todo';

  return (
    <Paper withBorder p="sm">
      <Stack gap="xs">
        <Text ff="monospace" fw={500}>
          {group.path}
        </Text>
        <ChangeList title={t(`${prefix}.rolesGranted`)} items={group.rolesGranted.map((r) => roleLabel(r, realmLabel))} />
        <ChangeList title={t(`${prefix}.rolesRevoked`)} items={group.rolesRevoked.map((r) => roleLabel(r, realmLabel))} />
        <ChangeList title={t(`${prefix}.attributesWritten`)} items={group.attributesWritten} />
        <ChangeList title={t(`${prefix}.attributesRemoved`)} items={group.attributesRemoved} />
      </Stack>
    </Paper>
  );
}

// A heading and its names, or nothing when there are none
function ChangeList({ title, items }: { title: string; items: string[] }) {
  if (items.length === 0) {
    return null;
  }
  return (
    <div>
      <Text size="sm" c="dimmed">
        {title}
      </Text>
      <Group gap="xs">
        {items.map((item) => (
          <Code key={item}>{item}</Code>
        ))}
      </Group>
    </div>
  );
}

function Warning({ warning }: { warning: RealignWarning }) {
  const { t } = useTranslation();
  return (
    <Alert color="yellow">
      <Text ff="monospace" size="sm">
        {warning.path}
        {warning.role !== null && ` (${roleLabel(warning.role, t('realign.realmRole'))})`}
      </Text>
      <Text size="sm">{t(`realign.warning.${warning.code}`)}</Text>
    </Alert>
  );
}
