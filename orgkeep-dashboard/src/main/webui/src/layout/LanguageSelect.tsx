import { Select } from '@mantine/core';
import { useTranslation } from 'react-i18next';
import { chooseLanguage, languageNames, supportedLanguages, type Language } from '../i18n';

// The language selector of the header: like an HTML <select>, one option per supported language.
// Picking one changes the texts at once (every component that calls useTranslation() renders again) and remembers it.
export default function LanguageSelect() {
  const { i18n, t } = useTranslation();

  return (
    <Select
      data={supportedLanguages.map((lang) => ({ value: lang, label: languageNames[lang] }))}
      value={i18n.resolvedLanguage}
      // value is null when the user clicks the selected option again: nothing to do then
      onChange={(value) => value && chooseLanguage(value as Language)}
      allowDeselect={false}
      size="xs"
      w={110}
      aria-label={t('layout.language')}
    />
  );
}
