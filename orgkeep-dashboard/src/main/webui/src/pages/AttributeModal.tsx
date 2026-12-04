import { Alert, Button, Group, Modal, Stack, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useTranslation } from 'react-i18next';
import { type OrgAttribute, useSetOrgAttribute } from '../api/attributes';

interface AttributeModalProps {
  org: string;
  opened: boolean;
  onClose: () => void;
  // the attribute being edited; null = adding a new one
  attribute: OrgAttribute | null;
}

// Adds an integrator attribute to the organisation, or replaces the value of an existing one (realm owner only):
// PUT /admin/organisations/{org}/attributes/{key}. The key cannot be changed once set, so editing only offers the
// value; the parent gives this component a key tied to the attribute being edited, so it starts again from its
// current value (useForm only reads its initial values once).
export default function AttributeModal({ org, opened, onClose, attribute }: AttributeModalProps) {
  const { t } = useTranslation();
  const set = useSetOrgAttribute(org);
  const editing = attribute !== null;

  const form = useForm({
    initialValues: { key: attribute?.key ?? '', value: attribute?.value ?? '' },
  });

  function close() {
    form.reset();
    set.reset();
    onClose();
  }

  const submit = form.onSubmit((values) =>
    set.mutate({ key: values.key.trim(), value: values.value }, { onSuccess: close }),
  );

  return (
    <Modal
      opened={opened}
      onClose={close}
      title={
        editing
          ? t('orgDetail.attributes.modal.editTitle', { key: attribute?.key })
          : t('orgDetail.attributes.modal.addTitle', { org })
      }
      // only Cancel or a successful submit should close this: outside click, Escape and the X button would discard the input
      closeOnClickOutside={false}
      closeOnEscape={false}
      withCloseButton={false}
    >
      <form onSubmit={submit}>
        <Stack>
          <TextInput
            label={t('orgDetail.attributes.modal.key')}
            description={t('orgDetail.attributes.modal.keyDescription')}
            disabled={editing}
            withAsterisk
            data-autofocus={!editing}
            {...form.getInputProps('key')}
          />
          <TextInput
            label={t('orgDetail.attributes.modal.value')}
            withAsterisk
            data-autofocus={editing}
            {...form.getInputProps('value')}
          />
          {set.error && (
            <Alert color="red" title={t('common.failed')}>
              {set.error.message}
            </Alert>
          )}
          <Group justify="flex-end">
            <Button variant="default" onClick={close}>
              {t('common.cancel')}
            </Button>
            <Button type="submit" loading={set.isPending}>
              {t('common.save')}
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
