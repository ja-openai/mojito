// @vitest-environment node
import { afterEach, describe, expect, it, vi } from 'vitest';

import { fetchConfigurationHistory } from './configuration-history';

afterEach(() => vi.unstubAllGlobals());

describe('configuration history API', () => {
  it.each([
    { repositoryId: undefined, beforeId: undefined, path: '/api/translation-locales/history' },
    { repositoryId: 7, beforeId: 12, path: '/api/repositories/7/settings/history?beforeId=12' },
  ])('loads $path', async ({ repositoryId, beforeId, path }) => {
    const page = { items: [], nextBeforeId: null };
    const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(Response.json(page));
    vi.stubGlobal('fetch', fetchMock);
    await expect(fetchConfigurationHistory(repositoryId, beforeId)).resolves.toEqual(page);
    expect(fetchMock).toHaveBeenCalledExactlyOnceWith(path, { credentials: 'same-origin' });
  });

  it('surfaces a history load error', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn<typeof fetch>().mockResolvedValue(new Response('History unavailable', { status: 503 })),
    );
    await expect(fetchConfigurationHistory()).rejects.toThrow('History unavailable');
  });
});
