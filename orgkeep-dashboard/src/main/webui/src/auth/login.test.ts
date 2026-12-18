import { beforeEach, describe, expect, it } from 'vitest';
import { loginUrl } from './login';

// describe groups the tests of one unit, it() is one test: like a JUnit class and its @Test methods.
describe('loginUrl', () => {
  // jsdom gives each test file its own localStorage, but it is shared by the tests of the file: start from empty
  beforeEach(() => {
    localStorage.clear();
  });

  it('has no language when none was chosen: Keycloak follows the browser', () => {
    expect(loginUrl()).toBe('/api/auth/login');
  });

  it('forwards the chosen language as ui_locales', () => {
    localStorage.setItem('orgkeep.language', 'fr');

    expect(loginUrl()).toBe('/api/auth/login?ui_locales=fr');
  });

  it('ignores a stored language that is not supported', () => {
    localStorage.setItem('orgkeep.language', 'xx');

    expect(loginUrl()).toBe('/api/auth/login');
  });
});
