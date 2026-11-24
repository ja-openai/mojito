// @vitest-environment node
import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  fetchIntegrityCheckerConfigurations,
  fetchRepositoryIntegrityCheckers,
  saveIntegrityCheckerConfiguration,
  updateRepositoryIntegrityCheckers,
} from './integrity-checker-configurations';

afterEach(() => vi.unstubAllGlobals());
describe('integrity checker configuration API', () => {
  it('creates and edits named configurations with exact checker rules', async () => {
    const fetchMock = vi
      .fn<typeof fetch>()
      .mockImplementation(() => Promise.resolve(Response.json({ id: 4 })));
    vi.stubGlobal('fetch', fetchMock);
    const values = {
      name: 'python-monorepo',
      rules: [{ assetExtension: 'json', integrityCheckerType: 'PYTHON_FPRINT' }],
    };
    await saveIntegrityCheckerConfiguration(values);
    await saveIntegrityCheckerConfiguration({ ...values, id: 4 });
    expect(fetchMock.mock.calls).toEqual([
      [
        '/api/integrity-checker-configurations',
        {
          credentials: 'same-origin',
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(values),
        },
      ],
      [
        '/api/integrity-checker-configurations/4',
        {
          credentials: 'same-origin',
          method: 'PUT',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(values),
        },
      ],
    ]);
  });
  it.each([4, null])('saves repository configuration selection %s', async (configurationId) => {
    const selection = {
      configurationId,
      configurationName: null,
      localRules: [],
      effectiveRules: [],
    };
    const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(Response.json(selection));
    vi.stubGlobal('fetch', fetchMock);
    await expect(updateRepositoryIntegrityCheckers(7, configurationId)).resolves.toEqual(selection);
    expect(fetchMock).toHaveBeenCalledWith('/api/repositories/7/integrity-checkers', {
      credentials: 'same-origin',
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ configurationId }),
    });
  });
  it('loads choices and repository selection separately and preserves server errors', async () => {
    const fetchMock = vi
      .fn<typeof fetch>()
      .mockResolvedValueOnce(Response.json({ configurations: [], checkerTypes: [] }))
      .mockResolvedValueOnce(Response.json({ configurationId: null }))
      .mockResolvedValue(new Response('Invalid checker rule', { status: 400 }));
    vi.stubGlobal('fetch', fetchMock);
    await expect(fetchIntegrityCheckerConfigurations()).resolves.toEqual({
      configurations: [],
      checkerTypes: [],
    });
    await expect(fetchRepositoryIntegrityCheckers(7)).resolves.toEqual({ configurationId: null });
    expect(fetchMock).toHaveBeenNthCalledWith(2, '/api/repositories/7/integrity-checkers', {
      credentials: 'same-origin',
    });
    await expect(saveIntegrityCheckerConfiguration({ name: 'example', rules: [] })).rejects.toThrow(
      'Invalid checker rule',
    );
  });
});
