import { afterEach, describe, expect, it, vi } from 'vitest';

import { saveSourceChangeBundle, type SourceChangeBundle } from './source-change-bundles';

afterEach(() => vi.unstubAllGlobals());

describe('source change API', () => {
  it('does not change explicit preview or apply semantics', async () => {
    const payload: SourceChangeBundle = {
      importId: 'test-import',
      dryRun: true,
      strings: [],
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

  it('passes cancellation to preview requests without interrupting apply', async () => {
    const controller = new AbortController();
    const payload: SourceChangeBundle = {
      importId: 'test-import',
      dryRun: true,
      strings: [],
    };
    const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(new Response('{}')));
    vi.stubGlobal('fetch', fetchMock);
    await saveSourceChangeBundle(payload, { signal: controller.signal });
    await saveSourceChangeBundle({ ...payload, dryRun: false }, { signal: controller.signal });
    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      '/api/source-change-bundles/save',
      expect.objectContaining({ signal: controller.signal }),
    );
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      '/api/source-change-bundles/save',
      expect.objectContaining({ signal: undefined }),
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
    await expect(
      saveSourceChangeBundle({ importId: 'test', dryRun: true, strings: [] }),
    ).rejects.toThrow('newSource is required');
  });
});
