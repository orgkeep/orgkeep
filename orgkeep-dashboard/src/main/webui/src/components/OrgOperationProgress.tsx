import { Progress, Stack, Text } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import type { OrgOperation } from '../api/organisations';

// The progress of a running background job of an organisation (disabling or enabling): a bar and "done / total members",
// or "Waiting to start…" while the job is queued. Shared by the organisation page and the notice of the other pages.
export default function OrgOperationProgress({ operation }: { operation: OrgOperation }) {
  const { t } = useTranslation();
  // total is null while the job is queued or listing the members: a full, animated bar, as "indeterminate"
  const known = operation.done !== null && operation.total !== null && operation.total > 0;
  const percent = known ? (operation.done! / operation.total!) * 100 : 100;
  return (
    <Stack gap={4} maw={500}>
      <Progress value={percent} animated={!known} />
      <Text size="xs" c="dimmed">
        {known
          ? t('orgDetail.operation.progress', { done: operation.done, total: operation.total })
          : t('orgDetail.operation.queued')}
      </Text>
    </Stack>
  );
}
