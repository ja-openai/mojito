import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import {
  getReviewProjectSearchEnabledKey,
  loadReviewProjectSearchEnabled,
  REVIEW_PROJECT_SEARCH_ENABLED_KEY,
} from './reviewProjectSearchPreference';

describe('reviewProjectSearchPreference', () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('defaults off and ignores preferences for another account or the whole browser', () => {
    window.localStorage.setItem(REVIEW_PROJECT_SEARCH_ENABLED_KEY, 'true');
    window.localStorage.setItem(getReviewProjectSearchEnabledKey('admin@example.com'), 'true');

    expect(loadReviewProjectSearchEnabled('translator@example.com')).toBe(false);
    expect(loadReviewProjectSearchEnabled('admin@example.com')).toBe(true);
  });

  it('loads enabled state for the trimmed username and defaults off when absent', () => {
    const username = ' translator@example.com ';
    const key = getReviewProjectSearchEnabledKey(username);

    expect(key).toBe(`${REVIEW_PROJECT_SEARCH_ENABLED_KEY}.translator%40example.com`);
    window.localStorage.setItem(key, 'true');
    expect(loadReviewProjectSearchEnabled('translator@example.com')).toBe(true);

    window.localStorage.removeItem(key);
    expect(loadReviewProjectSearchEnabled(username)).toBe(false);
  });

  it('only accepts an explicitly enabled preference', () => {
    window.localStorage.setItem(getReviewProjectSearchEnabledKey('translator'), 'invalid');
    expect(loadReviewProjectSearchEnabled('translator')).toBe(false);
  });

  it('defaults off when storage reads are unavailable', () => {
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new DOMException('Storage unavailable', 'SecurityError');
    });

    expect(loadReviewProjectSearchEnabled('translator')).toBe(false);
  });
});
