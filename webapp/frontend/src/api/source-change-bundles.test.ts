import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  exportSourceChangeBundle,
  exportSourceChangeSearch,
  finalizeSourceChangeReview,
  saveSourceChangeBundle,
  type SourceChangeImport,
} from './source-change-bundles';

afterEach(() => vi.unstubAllGlobals());

describe('source change API', () => {
  it.each(['source', 'target'] as const)(
    'preserves a Workbench %s text search for batch export',
    async (searchAttribute) => {
      const fetchMock = vi.fn().mockResolvedValue(new Response('{}'));
      vi.stubGlobal('fetch', fetchMock);
      await exportSourceChangeSearch({
        search: {
          repositoryIds: [3],
          localeTags: ['fr'],
          searchAttribute,
          searchType: 'contains',
          searchText: 'save_%',
          usedFilter: 'USED',
          statusFilter: 'TRANSLATED',
          tmTextUnitCreatedAfter: '2027-01-01',
          limit: 100,
          offset: 100,
        },
        find: "'",
        replacement: '’',
        importId: 'import-1',
        cursor: 'next-page',
      });
      const request = fetchMock.mock.calls[0] as [string, RequestInit];
      if (typeof request[1].body !== 'string') throw new Error('Expected JSON text');
      const body = JSON.parse(request[1].body) as {
        search: Record<string, unknown>;
        cursor: string;
      };
      expect(request[0]).toBe('/api/source-change-bundles/search-export');
      expect(body.search).toMatchObject({
        repositoryIds: [3],
        localeTags: ['fr'],
        pluralFormFiltered: true,
        pluralFormExcluded: false,
        usedFilter: 'USED',
        statusFilter: 'TRANSLATED',
        tmTextUnitCreatedAfter: '2027-01-01',
        textSearch: {
          operator: 'AND',
          predicates: [{ field: searchAttribute, searchType: 'ILIKE', value: '%save\\_\\%%' }],
        },
      });
      expect(body.cursor).toBe('next-page');
    },
  );

  it('sends explicit apply for complete-batch review finalization', async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response('{}'));
    vi.stubGlobal('fetch', fetchMock);
    const request = {
      importId: 'import-1',
      itemIds: ['source-1', 'source-2'],
      reviewProject: { name: 'Copy review' },
      dryRun: false,
    };
    await finalizeSourceChangeReview(request);
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/source-change-bundles/finalize-review',
      expect.objectContaining({ body: JSON.stringify(request) }),
    );
  });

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

  it('passes cancellation to search and preview requests without interrupting apply', async () => {
    const controller = new AbortController();
    const payload: SourceChangeImport = {
      importId: 'test-import',
      dryRun: true,
      strings: [],
      reviewProject: null,
    };
    const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(new Response('{}')));
    vi.stubGlobal('fetch', fetchMock);
    await exportSourceChangeSearch(
      { search: { repositoryIds: [3], localeTags: ['fr'] }, find: "'", replacement: '’' },
      { signal: controller.signal },
    );
    await saveSourceChangeBundle(payload, { signal: controller.signal });
    await saveSourceChangeBundle({ ...payload, dryRun: false }, { signal: controller.signal });
    expect(fetchMock).toHaveBeenNthCalledWith(
      1,
      '/api/source-change-bundles/search-export',
      expect.objectContaining({ signal: controller.signal }),
    );
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      '/api/source-change-bundles/save',
      expect.objectContaining({ signal: controller.signal }),
    );
    expect(fetchMock).toHaveBeenNthCalledWith(
      3,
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
    await expect(exportSourceChangeBundle({ tmTextUnitIds: [] })).rejects.toThrow(
      'newSource is required',
    );
  });
});
