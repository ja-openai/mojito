// @vitest-environment node
import { afterEach, expect, it, vi } from 'vitest';

import { fetchConfigurationHistory, type HistoryScope } from './configuration-history';

afterEach(() => vi.unstubAllGlobals());

it.each<[HistoryScope, string]>([
  [7, '/api/repositories/7/settings/history'],
  ['translation', '/api/translation-locales/history'],
  [{ integrityConfigurationId: 7 }, '/api/integrity-checker-configurations/7/history'],
  ['generation', '/api/generation-excluded-locales/history'],
])('reads %s history with the requested cursor', async (scope, path) => {
  const page = { items: [], nextBeforeId: null };
  const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(Response.json(page));
  vi.stubGlobal('fetch', fetchMock);
  await expect(fetchConfigurationHistory(scope, 12)).resolves.toEqual(page);
  expect(fetchMock).toHaveBeenCalledExactlyOnceWith(`${path}?beforeId=12`, {
    credentials: 'same-origin',
  });
});
