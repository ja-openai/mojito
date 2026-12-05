// @vitest-environment node

import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  fetchRepositoryTargetLocales,
  fetchRepositoryTranslationContext,
  updateGlobalRepositoryLocaleSettings,
  updateRepositoryTargetLocaleOverride,
  updateRepositoryTranslationContext,
} from './repository-settings';

afterEach(() => vi.unstubAllGlobals());

it('can clear generation exclusions without sending translation locales', async () => {
  const changes = { generationExcludedLocaleTags: [] };
  const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(Response.json(changes));
  vi.stubGlobal('fetch', fetchMock);

  await expect(updateGlobalRepositoryLocaleSettings(changes)).resolves.toEqual(changes);
  expect(fetchMock).toHaveBeenCalledExactlyOnceWith('/api/global-settings/repository-locales', {
    method: 'PATCH',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(changes),
  });
});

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
    await expect(updateRepositoryTargetLocaleOverride(7, [])).rejects.toThrow(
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
});

describe('repository translation context API', () => {
  const settings = { overrideMode: null, defaultMode: 'USAGES' };

  it('loads the selected repository override and resolved default', async () => {
    const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(Response.json(settings));
    vi.stubGlobal('fetch', fetchMock);
    await expect(fetchRepositoryTranslationContext(7)).resolves.toEqual(settings);
    expect(fetchMock).toHaveBeenCalledExactlyOnceWith('/api/repositories/7/translation-context', {
      credentials: 'same-origin',
    });
  });

  it.each(['NONE', null] as const)('sets the repository override to %s', async (overrideMode) => {
    const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(Response.json(settings));
    vi.stubGlobal('fetch', fetchMock);
    const update = {
      overrideMode,
      recommendationMode: 'AUTO' as const,
      configuredTranslateType: null,
      configuredRelatedStringsType: null,
    };
    await expect(updateRepositoryTranslationContext(7, update)).resolves.toEqual(settings);
    expect(fetchMock).toHaveBeenCalledExactlyOnceWith('/api/repositories/7/translation-context', {
      method: 'PUT',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(update),
    });
  });
});
