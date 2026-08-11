// @vitest-environment node

import { afterEach, describe, expect, it, vi } from 'vitest';

import { translateText } from './text-translation';

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('translateText', () => {
  it('posts source text and its target locale', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: () => Promise.resolve({ translation: '[fr] Hello world' }),
    });
    vi.stubGlobal('fetch', fetchMock);

    await expect(translateText({ source: 'Hello world', targetLocale: 'fr' })).resolves.toEqual({
      translation: '[fr] Hello world',
    });
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/text-translation',
      expect.objectContaining({
        method: 'POST',
        credentials: 'same-origin',
        body: JSON.stringify({ source: 'Hello world', targetLocale: 'fr' }),
      }),
    );
  });

  it('surfaces translation request failures', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: false,
        text: () => Promise.resolve('Translation is unavailable'),
      }),
    );

    await expect(translateText({ source: 'Hello world', targetLocale: 'fr' })).rejects.toThrow(
      'Translation is unavailable',
    );
  });
});
