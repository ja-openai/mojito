// @vitest-environment node

import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  fetchGlobalTranslationLocales,
  updateGlobalTranslationLocales,
} from './translation-locales';

afterEach(() => vi.unstubAllGlobals());

describe('global translation locales API', () => {
  it('loads the global list', async () => {
    const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(Response.json(['fr', 'ja']));
    vi.stubGlobal('fetch', fetchMock);
    await expect(fetchGlobalTranslationLocales()).resolves.toEqual(['fr', 'ja']);
    expect(fetchMock).toHaveBeenCalledExactlyOnceWith('/api/translation-locales', {
      credentials: 'same-origin',
    });
  });

  it.each([{ tags: ['fr', 'ja'] }, { tags: [] }])('saves the full list $tags', async ({ tags }) => {
    const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(Response.json(tags));
    vi.stubGlobal('fetch', fetchMock);
    await expect(updateGlobalTranslationLocales(tags)).resolves.toEqual(tags);
    expect(fetchMock).toHaveBeenCalledExactlyOnceWith('/api/translation-locales', {
      method: 'PUT',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(tags),
    });
  });

  it('surfaces load and save errors', async () => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn<typeof fetch>()
        .mockImplementation(() =>
          Promise.resolve(new Response('Global locale update rejected', { status: 409 })),
        ),
    );
    await expect(fetchGlobalTranslationLocales()).rejects.toThrow('Global locale update rejected');
    await expect(updateGlobalTranslationLocales([])).rejects.toThrow(
      'Global locale update rejected',
    );
  });
});
