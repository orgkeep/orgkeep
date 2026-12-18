import { MantineProvider } from '@mantine/core';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';
import i18n from '../i18n';
import LanguageSelect from './LanguageSelect';

describe('LanguageSelect', () => {
  beforeEach(async () => {
    localStorage.clear();
    await i18n.changeLanguage('en');
  });

  // render() mounts the component in the fake browser, like starting a Spring slice test. Mantine components need
  // its provider around them; env="test" turns off its transitions and portals, which jsdom cannot play.
  function renderSelect() {
    render(
      <MantineProvider env="test">
        <LanguageSelect />
      </MantineProvider>,
    );
  }

  it('shows the current language, in its own language', () => {
    renderSelect();

    // screen is what the user sees; getByRole looks for an element like a user would, by what it is
    expect(screen.getByRole('combobox', { name: 'Language' })).toHaveValue('English');
  });

  it('changes the language and remembers the choice when another one is picked', async () => {
    // userEvent plays what a user does (click, type), event after event, like a real browser
    const user = userEvent.setup();
    renderSelect();

    await user.click(screen.getByRole('combobox', { name: 'Language' }));
    await user.click(await screen.findByRole('option', { name: 'Français' }));

    expect(i18n.language).toBe('fr');
    expect(localStorage.getItem('orgkeep.language')).toBe('fr');
    // the label of the selector is itself translated: the component rendered again in French
    expect(screen.getByRole('combobox', { name: 'Langue' })).toHaveValue('Français');
  });
});
