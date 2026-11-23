// @vitest-environment node

import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  fetchRepositoryTargetLocales,
  fetchRepositoryTranslationContext,
  updateRepositoryTargetLocaleOverride,
  updateRepositoryTargetLocales,
  updateRepositoryTranslationContext,
} from './repository-settings';

afterEach(() => vi.unstubAllGlobals());

describe('repository target locales API', () => {
  it('loads the source and saved targets for the selected repository', async () => {
    const settings = { sourceLocaleTag: 'en', targetLocaleTags: ['fr', 'ja'] };
    const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(Response.json(settings));
    vi.stubGlobal('fetch', fetchMock);

    await expect(fetchRepositoryTargetLocales(7)).resolves.toEqual(settings);
    expect(fetchMock).toHaveBeenCalledExactlyOnceWith('/api/repositories/7/target-locales', {
      credentials: 'same-origin',
    });
  });

  it.each([{ tags: ['fr', 'ja'] }, { tags: [] }])(
    'saves a raw target list without patching repository metadata',
    async ({ tags }) => {
      const settings = { sourceLocaleTag: 'en', targetLocaleTags: tags };
      const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(Response.json(settings));
      vi.stubGlobal('fetch', fetchMock);

      await expect(updateRepositoryTargetLocales(7, tags)).resolves.toEqual(settings);
      expect(fetchMock).toHaveBeenCalledExactlyOnceWith('/api/repositories/7/target-locales', {
        method: 'PUT',
        credentials: 'same-origin',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(tags),
      });
    },
  );

  it('preserves server errors for reads and writes', async () => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn<typeof fetch>()
        .mockImplementation(() =>
          Promise.resolve(new Response('fr-CA still inherits from fr', { status: 400 })),
        ),
    );

    await expect(fetchRepositoryTargetLocales(7)).rejects.toThrow('fr-CA still inherits from fr');
    await expect(updateRepositoryTargetLocales(7, [])).rejects.toThrow(
      'fr-CA still inherits from fr',
    );
  });

  it.each([
    { overrideLocaleTags: null },
    { overrideLocaleTags: [] },
    { overrideLocaleTags: ['fr', 'ja'] },
  ])(
    'saves the full override $overrideLocaleTags while distinguishing inheritance from no targets',
    async ({ overrideLocaleTags }) => {
      const settings = {
        sourceLocaleTag: 'en',
        targetLocaleTags: overrideLocaleTags ?? ['fr'],
        globalLocaleTags: ['fr'],
        overrideLocaleTags,
      };
      const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(Response.json(settings));
      vi.stubGlobal('fetch', fetchMock);

      await expect(updateRepositoryTargetLocaleOverride(7, overrideLocaleTags)).resolves.toEqual(
        settings,
      );
      expect(fetchMock).toHaveBeenCalledExactlyOnceWith(
        '/api/repositories/7/target-locales/override',
        {
          method: 'PUT',
          credentials: 'same-origin',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ overrideLocaleTags }),
        },
      );
    },
  );

  it('preserves an override save error', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn<typeof fetch>().mockResolvedValue(new Response('Locale conflict', { status: 409 })),
    );
    await expect(updateRepositoryTargetLocaleOverride(7, null)).rejects.toThrow('Locale conflict');
  });
});

describe('repository translation context API', () => {
  const settings = {
    overrideMode: null,
    fallbackMode: 'ASSET',
    fallbackSource: 'DEPLOYMENT',
    effectiveMode: 'ASSET',
    effectiveSource: 'DEPLOYMENT',
  };

  it('loads the selected repository override and resolved default', async () => {
    const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(Response.json(settings));
    vi.stubGlobal('fetch', fetchMock);
    await expect(fetchRepositoryTranslationContext(7)).resolves.toEqual(settings);
    expect(fetchMock).toHaveBeenCalledExactlyOnceWith('/api/repositories/7/translation-context', {
      credentials: 'same-origin',
    });
  });

  it.each([null, 'NONE', 'USAGES', 'ASSET', 'ID_PREFIX'])(
    'writes only the selected override %s, preserving explicit null and NONE',
    async (overrideMode) => {
      const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(Response.json(settings));
      vi.stubGlobal('fetch', fetchMock);
      await expect(updateRepositoryTranslationContext(7, overrideMode)).resolves.toEqual(settings);
      expect(fetchMock).toHaveBeenCalledExactlyOnceWith('/api/repositories/7/translation-context', {
        method: 'PUT',
        credentials: 'same-origin',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ overrideMode }),
      });
    },
  );

  it('surfaces load and save failures', async () => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn<typeof fetch>()
        .mockImplementation(() =>
          Promise.resolve(new Response('Repository unavailable', { status: 404 })),
        ),
    );
    await expect(fetchRepositoryTranslationContext(7)).rejects.toThrow('Repository unavailable');
    await expect(updateRepositoryTranslationContext(7, null)).rejects.toThrow(
      'Repository unavailable',
    );
  });
});
