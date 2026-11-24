// @vitest-environment node

import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  fetchRepositoryTargetLocales,
  fetchRepositoryTranslationContext,
  updateRepositorySettings,
} from './repository-settings';

afterEach(() => vi.unstubAllGlobals());

describe('atomic repository settings API', () => {
  it('sends all three settings together, preserving null inheritance and empty overrides', async () => {
    const update = {
      targetLocaleTags: null,
      contextMode: 'NONE',
      generationExcludedLocaleTags: [],
    };
    const result = { targetLocales: {}, translationContext: {}, generationExclusions: {} };
    const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(Response.json(result));
    vi.stubGlobal('fetch', fetchMock);
    await expect(updateRepositorySettings(7, update)).resolves.toEqual(result);
    expect(fetchMock).toHaveBeenCalledExactlyOnceWith('/api/repositories/7/settings', {
      method: 'PUT',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(update),
    });
  });

  it('surfaces atomic save failures without making section requests', async () => {
    const fetchMock = vi
      .fn<typeof fetch>()
      .mockResolvedValue(new Response('Locale dependency prevents saving', { status: 400 }));
    vi.stubGlobal('fetch', fetchMock);
    await expect(
      updateRepositorySettings(7, {
        targetLocaleTags: [],
        contextMode: null,
        generationExcludedLocaleTags: null,
      }),
    ).rejects.toThrow('Locale dependency prevents saving');
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it.each([null, 3])(
    'preserves an explicit integrity configuration selection %s',
    async (configurationId) => {
      const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(Response.json({}));
      vi.stubGlobal('fetch', fetchMock);
      const update = {
        targetLocaleTags: null,
        contextMode: null,
        generationExcludedLocaleTags: null,
        integrityCheckers: { configurationId },
      };
      await updateRepositorySettings(7, update);
      expect(fetchMock).toHaveBeenCalledWith(
        '/api/repositories/7/settings',
        expect.objectContaining({ body: JSON.stringify(update) }),
      );
    },
  );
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

  it('preserves server errors for reads', async () => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn<typeof fetch>()
        .mockImplementation(() =>
          Promise.resolve(new Response('fr-CA still inherits from fr', { status: 400 })),
        ),
    );

    await expect(fetchRepositoryTargetLocales(7)).rejects.toThrow('fr-CA still inherits from fr');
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

  it('surfaces load failures', async () => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn<typeof fetch>()
        .mockImplementation(() =>
          Promise.resolve(new Response('Repository unavailable', { status: 404 })),
        ),
    );
    await expect(fetchRepositoryTranslationContext(7)).rejects.toThrow('Repository unavailable');
  });
});
