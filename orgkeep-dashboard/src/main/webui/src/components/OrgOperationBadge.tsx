import { Badge } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { isRunning, type OrgOperation } from '../api/organisations';

// Shown next to the status of an organisation that is being disabled or enabled in the background:
// "Disabling…" / "Enabling…" while the job runs, an orange "Stopped" when it failed. Nothing without a job.
export default function OrgOperationBadge({ operation }: { operation: OrgOperation | null }) {
  const { t } = useTranslation();

  if (operation === null) {
    return null;
  }
  if (!isRunning(operation)) {
    return (
      <Badge color="orange" variant="light">
        {t('organisations.status.stopped')}
      </Badge>
    );
  }
  return (
    <Badge color="blue" variant="light">
      {t(operation.type === 'DISABLING' ? 'organisations.status.disabling' : 'organisations.status.enabling')}
    </Badge>
  );
}
