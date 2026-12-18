import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import i18n, { chooseLanguage, resources, storedLanguage, supportedLanguages } from './index';

describe('i18n', () => {
  beforeEach(async () => {
    localStorage.clear();
    await i18n.changeLanguage('en');
  });

  // puts back what vi.spyOn replaced (a Mockito spy is not reset by itself either)
  afterEach(() => {
    vi.restoreAllMocks();
  });

  describe('storedLanguage', () => {
    it('is null when nothing was chosen', () => {
      expect(storedLanguage()).toBeNull();
    });

    it('is the supported language that was stored', () => {
      localStorage.setItem('orgkeep.language', 'fr');

      expect(storedLanguage()).toBe('fr');
    });

    it('ignores an unknown language and leaves it alone', () => {
      localStorage.setItem('orgkeep.language', 'xx');

      expect(storedLanguage()).toBeNull();
      expect(localStorage.getItem('orgkeep.language')).toBe('xx');
    });

    it('is null when the browser disables the storage', () => {
      // spyOn replaces the method of Storage: a Mockito spy
      vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
        throw new Error('storage disabled');
      });

      expect(storedLanguage()).toBeNull();
    });
  });

  describe('chooseLanguage', () => {
    it('changes the language, remembers it and updates <html lang>', async () => {
      chooseLanguage('fr');

      await vi.waitFor(() => expect(i18n.language).toBe('fr'));
      expect(localStorage.getItem('orgkeep.language')).toBe('fr');
      expect(document.documentElement.lang).toBe('fr');

      chooseLanguage('en');

      await vi.waitFor(() => expect(i18n.language).toBe('en'));
      expect(document.documentElement.lang).toBe('en');
    });

    it('still changes the language when the browser disables the storage', async () => {
      vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
        throw new Error('storage disabled');
      });

      chooseLanguage('fr');

      await vi.waitFor(() => expect(i18n.language).toBe('fr'));
    });
  });

  describe('resources', () => {
    it('has a translation for each supported language, with the same keys as English', () => {
      const keysOf = (lang: keyof typeof resources) => Object.keys(resources[lang].translation).sort();

      for (const lang of supportedLanguages) {
        expect(keysOf(lang)).toEqual(keysOf('en'));
      }
    });
  });
});
