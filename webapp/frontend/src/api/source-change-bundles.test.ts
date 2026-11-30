import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  exportSourceChangeBundle,
  saveSourceChangeBundle,
  type SourceChangeImport,
} from './source-change-bundles';

afterEach(() => vi.unstubAllGlobals());

describe('source change API', () => {
  it('exports requested sources and locales with same-origin credentials', async () => {
    const response = { importId: 'test-import', dryRun: true, strings: [], reviewProject: null };
    const fetchMock = vi.fn().mockResolvedValue(new Response(JSON.stringify(response)));
    vi.stubGlobal('fetch', fetchMock);
    expect(await exportSourceChangeBundle({ tmTextUnitIds: [3], locales: ['fr'] })).toEqual(
      response,
    );
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/source-change-bundles/export',
      expect.objectContaining({
        method: 'POST',
        credentials: 'same-origin',
        body: JSON.stringify({ tmTextUnitIds: [3], locales: ['fr'] }),
      }),
    );
  });

  it('does not change explicit preview or apply semantics', async () => {
    const payload: SourceChangeImport = {
      importId: 'test-import',
      dryRun: true,
      strings: [],
      reviewProject: null,
    };
    const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(new Response('{}')));
    vi.stubGlobal('fetch', fetchMock);
    await saveSourceChangeBundle(payload);
    await saveSourceChangeBundle({ ...payload, dryRun: false });
    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      '/api/source-change-bundles/save',
      expect.objectContaining({ body: JSON.stringify(payload) }),
    );
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      '/api/source-change-bundles/save',
      expect.objectContaining({ body: JSON.stringify({ ...payload, dryRun: false }) }),
    );
  });

  it('uses the server validation message for invalid requests', async () => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn()
        .mockResolvedValue(
          new Response(JSON.stringify({ message: 'newSource is required' }), { status: 400 }),
        ),
    );
    await expect(exportSourceChangeBundle({ tmTextUnitIds: [] })).rejects.toThrow(
      'newSource is required',
    );
  });
});
