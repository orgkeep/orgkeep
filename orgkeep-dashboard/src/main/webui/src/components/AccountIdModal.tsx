import { Alert, Button, Group, Modal, Stack, Text, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useTranslation } from 'react-i18next';

interface AccountIdModalProps {
  opened: boolean;
  onClose: () => void;
  // the member or service account whose account id is set, shown in the title
  target: string;
  // the account id already on record, to edit it; null the first time (none set yet)
  currentAccountId: string | null;
  pending: boolean;
  error: Error | null;
  onSubmit: (accountId: string) => void;
}

// Sets or replaces the account id of a member or a service account (realm owner only): the realm owner's own
// reference for its customer's account, unique in the realm. Removing it is a plain confirmation (ConfirmModal),
// opened next to this one by the caller.
export default function AccountIdModal({ opened, onClose, target, currentAccountId, pending, error, onSubmit }: AccountIdModalProps) {
  const { t } = useTranslation();
  const editing = currentAccountId !== null;

  const form = useForm({
    // read once, when the component is created: the caller gives it a key tied to the current value (see
    // ServiceAccountPage and OrganisationPage) so it starts again from it after a save
    initialValues: { accountId: currentAccountId ?? '' },
  });

  function close() {
    form.reset();
    onClose();
  }

  const submit = form.onSubmit((values) => onSubmit(values.accountId.trim()));

  return (
    <Modal
      opened={opened}
      onClose={close}
      title={editing ? t('accountId.modal.editTitle', { target }) : t('accountId.modal.setTitle', { target })}
      // only Cancel or a successful submit should close this: outside click, Escape and the X button would discard the input
      closeOnClickOutside={false}
      closeOnEscape={false}
      withCloseButton={false}
    >
      <form onSubmit={submit}>
        <Stack>
          <Text size="sm" c="dimmed">
            {t('accountId.modal.description')}
          </Text>
          <TextInput
            label={t('accountId.modal.fieldLabel')}
            withAsterisk
            data-autofocus
            {...form.getInputProps('accountId')}
          />
          {error && (
            <Alert color="red" title={t('common.failed')}>
              {error.message}
            </Alert>
          )}
          <Group justify="flex-end">
            <Button variant="default" onClick={close}>
              {t('common.cancel')}
            </Button>
            <Button type="submit" loading={pending}>
              {t('common.save')}
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
