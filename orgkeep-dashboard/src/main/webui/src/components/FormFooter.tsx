import { Alert, Button, Group } from '@mantine/core';
import { useTranslation } from 'react-i18next';

type FormFooterProps = {
  // the error of the save request (the mutation's "error"), shown as is
  error: Error | null;
  // the save request succeeded (the mutation's "isSuccess")
  isSuccess: boolean;
  // the save request is running (the mutation's "isPending")
  isPending: boolean;
  // the form has unsaved changes (form.isDirty()): Cancel and Save are only enabled then
  isDirty: boolean;
  // puts the form back to its saved values (form.reset)
  onCancel: () => void;
  // the text of the green alert, shown after a save while the form is clean
  savedMessage: string;
};

// The bottom of a settings form that is saved with one button: the error of the last save, the "saved" message,
// then Cancel and Save. It goes inside the <form>: Save is the submit button.
export default function FormFooter({ error, isSuccess, isPending, isDirty, onCancel, savedMessage }: FormFooterProps) {
  const { t } = useTranslation();
  return (
    <>
      {error && (
        <Alert color="red" title={t('common.failed')}>
          {error.message}
        </Alert>
      )}
      {isSuccess && !isDirty && <Alert color="green">{savedMessage}</Alert>}

      <Group justify="flex-end">
        <Button variant="default" onClick={onCancel} disabled={!isDirty}>
          {t('common.cancel')}
        </Button>
        <Button type="submit" loading={isPending} disabled={!isDirty}>
          {t('common.save')}
        </Button>
      </Group>
    </>
  );
}
