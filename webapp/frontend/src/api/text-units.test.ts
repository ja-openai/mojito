// @vitest-environment node

import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  fetchTranslationUpdatePolicy,
  importTextUnitsBatch,
  saveTextUnit,
  saveTranslationUpdatePolicy,
  searchTextUnits,
} from './text-units';

function mockSearchResponse() {
  const fetchMock = vi.fn().mockResolvedValue({
    ok: true,
    text: () => Promise.resolve(JSON.stringify({ results: [] })),
  });
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
}

function getPostedBody(fetchMock: ReturnType<typeof vi.fn>) {
  const requestInit = fetchMock.mock.calls[0]?.[1] as RequestInit;
  if (typeof requestInit.body !== 'string') {
    throw new Error('Expected request body to be a JSON string.');
  }
  return JSON.parse(requestInit.body) as Record<string, unknown>;
}

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe('saveTextUnit', () => {
  it.each([null, 30])(
    'preserves the explicit expected variant %s in the JSON request',
    async (id) => {
      const fetchMock = mockSearchResponse();
      await saveTextUnit({
        tmTextUnitId: 3,
        localeId: 17,
        target: 'Translation',
        status: 'APPROVED',
        includedInLocalizedFile: true,
        expectedVariantId: id,
      });
      expect(getPostedBody(fetchMock)).toHaveProperty('expectedVariantId', id);
    },
  );

  it('omits expectedVariantId for unchanged legacy callers', async () => {
    const fetchMock = mockSearchResponse();
    await saveTextUnit({
      tmTextUnitId: 3,
      localeId: 17,
      target: 'Translation',
      status: 'APPROVED',
      includedInLocalizedFile: true,
    });
    expect(getPostedBody(fetchMock)).not.toHaveProperty('expectedVariantId');
  });
});

describe('translation update policy', () => {
  it('addresses the source string and locale independently of a target variant', async () => {
    const fetchMock = mockSearchResponse();
    await fetchTranslationUpdatePolicy(3, 17);
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/textunits/3/update-policy?localeId=17',
      expect.objectContaining({ method: 'GET' }),
    );
    fetchMock.mockClear();
    await saveTranslationUpdatePolicy({
      tmTextUnitId: 3,
      localeId: 17,
      expectedUpdatePolicy: 'NORMAL',
      updatePolicy: 'READ_ONLY',
    });
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/textunits/3/update-policy?localeId=17',
      expect.objectContaining({ method: 'PUT' }),
    );
    expect(getPostedBody(fetchMock)).toEqual({
      expectedUpdatePolicy: 'NORMAL',
      updatePolicy: 'READ_ONLY',
    });
  });

  it('surfaces stale policy rejection rather than treating it as a saved setting', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: false,
        status: 409,
        text: () => Promise.resolve('Update policy changed'),
      }),
    );
    await expect(
      saveTranslationUpdatePolicy({
        tmTextUnitId: 3,
        localeId: 17,
        expectedUpdatePolicy: 'NORMAL',
        updatePolicy: 'PRESERVE',
      }),
    ).rejects.toMatchObject({ status: 409, message: 'Update policy changed' });
  });
});

describe('searchTextUnits', () => {
  it('keeps contains TextUnit ID searches out of the exact ID filter', async () => {
    const fetchMock = mockSearchResponse();

    await searchTextUnits({
      repositoryIds: [1],
      localeTags: ['fr-FR'],
      searchAttribute: 'tmTextUnitIds',
      searchType: 'contains',
      searchText: '30690',
    });

    const body = getPostedBody(fetchMock);

    expect(body).not.toHaveProperty('tmTextUnitIds');
    expect(body.textSearch).toEqual({
      operator: 'AND',
      predicates: [{ field: 'tmTextUnitIds', searchType: 'ILIKE', value: '%30690%' }],
    });
  });

  it('adds an exact ID filter for exact TextUnit ID searches', async () => {
    const fetchMock = mockSearchResponse();

    await searchTextUnits({
      repositoryIds: [],
      localeTags: ['fr-FR'],
      searchAttribute: 'tmTextUnitIds',
      searchType: 'exact',
      searchText: '30690, 30691',
    });

    expect(getPostedBody(fetchMock)).toMatchObject({
      tmTextUnitIds: [30690, 30691],
    });
  });

  it('does not extract exact TextUnit IDs from OR text search', async () => {
    const fetchMock = mockSearchResponse();

    await searchTextUnits({
      repositoryIds: [1],
      localeTags: ['fr-FR'],
      textSearch: {
        operator: 'OR',
        predicates: [
          { field: 'tmTextUnitIds', searchType: 'exact', value: '30690' },
          { field: 'source', searchType: 'exact', value: 'Other source' },
        ],
      },
    });

    expect(getPostedBody(fetchMock)).not.toHaveProperty('tmTextUnitIds');
  });

  it('passes explicit top-level TextUnit IDs through unchanged', async () => {
    const fetchMock = mockSearchResponse();

    await searchTextUnits({
      repositoryIds: [],
      localeTags: [],
      tmTextUnitIds: [30690, 30690, 30691],
    });

    expect(getPostedBody(fetchMock)).toMatchObject({
      tmTextUnitIds: [30690, 30691],
    });
  });
});

describe('importTextUnitsBatch', () => {
  it('waits longer than the default async timeout for imports', async () => {
    vi.useFakeTimers();
    vi.setSystemTime(0);
    const fetchMock = vi.fn((url: string) => {
      const body =
        url === '/api/textunitsBatch'
          ? { id: 123, allFinished: false }
          : { id: 123, allFinished: Date.now() >= 61_000 };

      return Promise.resolve({
        ok: true,
        text: () => Promise.resolve(JSON.stringify(body)),
      });
    });
    vi.stubGlobal('fetch', fetchMock);

    const importPromise = importTextUnitsBatch({ textUnits: [] });
    const importExpectation = expect(importPromise).resolves.toMatchObject({
      id: 123,
      isAllFinished: true,
    });

    await vi.advanceTimersByTimeAsync(61_000);

    await importExpectation;
  });
});

it('serializes a source-only search independently of target locales, statuses, and dates', async () => {
  const fetchMock = mockSearchResponse();
  await searchTextUnits({
    repositoryIds: [7],
    localeTags: ['fr'],
    sourceOnly: true,
    statusFilter: 'UNTRANSLATED',
    tmTextUnitVariantCreatedAfter: '2026-01-01T00:00:00Z',
    usedFilter: 'USED',
  });
  const body = getPostedBody(fetchMock);
  expect(body).toMatchObject({
    sourceOnly: true,
    localeTags: [],
    pluralFormFiltered: false,
    usedFilter: 'USED',
  });
  expect(body).not.toHaveProperty('statusFilter');
  expect(body).not.toHaveProperty('tmTextUnitVariantCreatedAfter');
});
