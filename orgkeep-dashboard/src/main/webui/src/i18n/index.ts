import i18n from 'i18next';
import { initReactI18next } from 'react-i18next';
import en from './en.json';
import fr from './fr.json';

// The texts of the UI, one JSON file per language: the counterpart of Spring's messages.properties /
// messages_fr.properties. English is the reference: every other language must have the same keys.
// Adding a language = a new JSON file with the same keys, and a line in `resources` and `supportedLanguages`.
export const resources = {
  en: { translation: en },
  // "satisfies": a key of en.json missing from fr.json is a compile error, not a silent fallback
  fr: { translation: fr satisfies typeof en },
} as const;

// Must have the same keys as `resources`.
export const supportedLanguages = ['en', 'fr'] as const;
export type Language = (typeof supportedLanguages)[number];

// Each name in its own language, on purpose not in the JSON files: a user who does not read the current language
// must still find theirs (an exception to "no text in components").
export const languageNames: Record<Language, string> = { en: 'English', fr: 'Français' };

const STORAGE_KEY = 'orgkeep.language';

function isSupported(lang: string | null): lang is Language {
  return supportedLanguages.some((supported) => supported === lang);
}

// The language the user picked in the selector, if any. localStorage can throw when the browser disables storage:
// then nothing is remembered. An unknown stored value is ignored (and left alone).
export function storedLanguage(): Language | null {
  try {
    const stored = localStorage.getItem(STORAGE_KEY);
    return isSupported(stored) ? stored : null;
  } catch {
    return null;
  }
}

// Changes the language of the UI and remembers it in this browser (not per user). The counterpart of Spring's
// LocaleChangeInterceptor + CookieLocaleResolver.
export function chooseLanguage(lang: Language): void {
  void i18n.changeLanguage(lang);
  try {
    localStorage.setItem(STORAGE_KEY, lang);
  } catch {
    // storage disabled: the choice only lasts until the page is reloaded
  }
}

// The first language of the browser that we support, else English
// (what Spring's AcceptHeaderLocaleResolver does with the Accept-Language header).
function browserLanguage(): Language {
  const preferred = navigator.languages.map((tag) => tag.split('-')[0]);
  return preferred.find(isSupported) ?? 'en';
}

// fire-and-forget: resources are bundled and initAsync is false, so init() resolves immediately
void i18n
  // makes i18n available to the useTranslation() hook in every component
  .use(initReactI18next)
  .init({
    resources,
    // the user's choice if there is one, else the browser's language
    lng: storedLanguage() ?? browserLanguage(),
    fallbackLng: 'en',
    // the texts are bundled with the app: no need to load them asynchronously
    initAsync: false,
    // React already escapes what it renders: escaping here too would show "&amp;" instead of "&"
    interpolation: { escapeValue: false },
  });

// keeps <html lang="..."> in sync, for screen readers and the browser's spell checker
document.documentElement.lang = i18n.language;
i18n.on('languageChanged', (lang) => {
  document.documentElement.lang = lang;
});

export default i18n;
