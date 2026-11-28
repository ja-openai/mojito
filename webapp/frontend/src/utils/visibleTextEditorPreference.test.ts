import { beforeEach, describe, expect, it } from 'vitest';

import {
  getVisibleTextEditorEnabledKey,
  loadVisibleTextEditorEnabled,
  VISIBLE_TEXT_EDITOR_ENABLED_KEY,
} from './visibleTextEditorPreference';

describe('visibleTextEditorPreference', () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  it('defaults to disabled per user', () => {
    expect(loadVisibleTextEditorEnabled('translator@example.com')).toBe(false);
  });

  it('loads enabled state per user and defaults off when absent', () => {
    const username = 'translator@example.com';
    const storageKey = getVisibleTextEditorEnabledKey(username);

    window.localStorage.setItem(storageKey, 'true');
    expect(loadVisibleTextEditorEnabled(username)).toBe(true);
    expect(loadVisibleTextEditorEnabled('admin@example.com')).toBe(false);

    window.localStorage.removeItem(storageKey);
    expect(loadVisibleTextEditorEnabled(username)).toBe(false);
  });

  it('ignores the legacy browser-level preference for signed-in users', () => {
    window.localStorage.setItem(VISIBLE_TEXT_EDITOR_ENABLED_KEY, 'true');

    expect(loadVisibleTextEditorEnabled('translator@example.com')).toBe(false);
  });
});
