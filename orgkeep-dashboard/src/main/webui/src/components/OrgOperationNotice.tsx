import { Alert, Stack, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { isRunning, type OrgOperation } from '../api/organisations';
import OrgOperationProgress from './OrgOperationProgress';

// Under the title of the pages of an organisation: explains why their actions are disabled while a job disables or
// enables the organisation. Nothing when no job runs (a failed job shows nothing here: the realm owner sees it, with
// Retry, on the organisation page). `operation` comes from useOrgLock.
export default function OrgOperationNotice({ operation }: { operation: OrgOperation | null }) {
  const { t } = useTranslation();
  if (operation === null || !isRunning(operation)) {
    return null;
  }
  return (
    <Alert
      color="blue"
      title={t(operation.type === 'DISABLING' ? 'orgOperation.notice.disabling' : 'orgOperation.notice.enabling')}
    >
      <Stack gap="xs">
        <Text size="sm">{t('orgOperation.notice.message')}</Text>
        <OrgOperationProgress operation={operation} />
      </Stack>
    </Alert>
  );
}
