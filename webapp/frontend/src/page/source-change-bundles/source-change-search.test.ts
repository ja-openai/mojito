import { afterEach, expect, it, vi } from 'vitest';

import type { ApiTextUnit } from '../../api/text-units';
import { findSourceChanges, loadSourceChangeItem } from './source-change-search';

const configured = (id: number, bcp47Tag: string) => ({
  locale: { id, bcp47Tag },
  parentLocale: null,
  toBeFullyTranslated: true,
});
const repositories = [
  {
    id: 4,
    name: 'sample',
    sourceLocale: { bcp47Tag: 'en' },
    repositoryLocales: [configured(5, 'de')],
  },
  {
    id: 8,
    name: 'other',
    sourceLocale: { bcp47Tag: 'es' },
    repositoryLocales: [configured(6, 'ja')],
  },
];
const row = (id: number, repositoryName = 'sample', locale = 'en'): ApiTextUnit => ({
  tmTextUnitId: id,
  used: true,
  name: 'button',
  assetId: 7,
  assetPath: 'labels.json',
  source: "Can't save",
  targetLocale: locale,
  repositoryName,
  localeId: 5,
});
function mockReads(read: (body: Record<string, unknown>) => ApiTextUnit[], source?: ApiTextUnit) {
  const fetchMock = vi.fn((url: string, options: RequestInit) => {
    if (url === '/api/textunits/1/source' && source) return Promise.resolve(Response.json(source));
    expect(url).toBe('/api/textunits/search-hybrid');
    if (typeof options.body !== 'string') throw new Error('Expected JSON request body');
    return Promise.resolve(
      Response.json({ results: read(JSON.parse(options.body) as Record<string, unknown>) }),
    );
  });
  vi.stubGlobal('fetch', fetchMock);
}
afterEach(() => vi.unstubAllGlobals());

it('uses the Workbench repository root locales for selection and reads all targets by ID', async () => {
  const first = row(1),
    second = row(2, 'other', 'es');
  const target = {
    ...first,
    targetLocale: 'de',
    tmTextUnitCurrentVariantId: 12,
    tmTextUnitVariantId: 13,
    target: 'Speichern',
    status: 'APPROVED' as const,
    includedInLocalizedFile: true,
  };
  const groups: unknown[] = [];
  mockReads((body) => {
    expect(body).not.toHaveProperty('sourceOnly');
    expect(body.pluralFormFiltered).toBe(false);
    if (body.tmTextUnitIds) {
      expect(body.tmTextUnitIds).toEqual([1, 2]);
      expect(body.localeTags).toEqual([]);
      expect(body.statusFilter).toBe('TRANSLATED');
      return [target];
    }
    groups.push([body.repositoryIds, body.localeTags]);
    return (body.repositoryIds as number[])[0] === 4 ? [first] : [second];
  });
  const result = await findSourceChanges({
    repositories,
    search: { repositoryIds: [4, 8], sourceOnly: true, localeTags: [] },
    find: "'",
    replacement: '’',
    onProgress: vi.fn(),
  });
  expect(groups).toEqual([
    [[4], ['en']],
    [[8], ['es']],
  ]);
  expect(result.strings.map((s) => [s.newSource, s.translations.length])).toEqual([
    ['Can’t save', 1],
    ['Can’t save', 1],
  ]);
  expect(result.strings[0].translations[0]).toMatchObject({
    locale: 'de',
    decision: 'REUSE',
    target: 'Speichern',
    tmTextUnitVariantId: 13,
  });
  expect(result.strings[1].translations[0]).toMatchObject({
    locale: 'ja',
    decision: 'SKIP',
    status: null,
    tmTextUnitCurrentVariantId: null,
    tmTextUnitVariantId: null,
  });
});

it('walks every matching page, selecting each source once across target locales', async () => {
  const donor = row(1000);
  const unchanged = Array.from({ length: 999 }, (_, i) => ({ ...row(i + 1), source: 'Save' }));
  const offsets: unknown[] = [];
  mockReads((body) => {
    if (body.tmTextUnitIds) {
      expect(body.tmTextUnitIds).toEqual([1000]);
      expect(body.statusFilter).toBe('TRANSLATED');
      return [{ ...donor, targetLocale: 'de', tmTextUnitVariantId: 8 }];
    }
    offsets.push(body.offset);
    expect(body).toMatchObject({ statusFilter: 'TRANSLATED', localeTags: ['fr', 'de'] });
    return body.offset === 0
      ? [...unchanged, { ...donor, targetLocale: 'fr' }]
      : [
          { ...donor, targetLocale: 'fr' },
          { ...donor, targetLocale: 'de' },
        ];
  });
  const result = await findSourceChanges({
    repositories,
    search: {
      repositoryIds: [4],
      localeTags: ['fr', 'de'],
      statusFilter: 'TRANSLATED',
      offset: 10,
      limit: 10,
    },
    find: "'",
    replacement: '’',
    onProgress: vi.fn(),
  });
  expect(offsets).toEqual([0, 999]);
  expect(result).toMatchObject({
    scannedSources: 1000,
    unchangedSources: 999,
    strings: [{ tmTextUnitId: 1000, translations: [{ locale: 'de' }] }],
  });
});

it('uses the source detail and normal search for the single-source editor', async () => {
  const source = row(1, 'other', 'es');
  mockReads((body) => {
    expect(body).toMatchObject({ tmTextUnitIds: [1], pluralFormFiltered: false });
    return [
      source,
      { ...source, targetLocale: 'en', tmTextUnitVariantId: 3, target: 'Save' },
      {
        ...source,
        targetLocale: 'de',
        tmTextUnitCurrentVariantId: 20,
        status: 'TRANSLATION_NEEDED',
      },
    ];
  }, source);
  const item = await loadSourceChangeItem(1);
  expect(item).toMatchObject({
    newSource: source.source,
    translations: [
      { locale: 'en', decision: 'REUSE', newTarget: 'Save' },
      { locale: 'de', decision: 'SKIP', tmTextUnitCurrentVariantId: 20, status: null },
    ],
  });
});

it('loads only existing translations for a thousand sources with sparse targets', async () => {
  const configuredTargets = Array.from({ length: 63 }, (_, i) => configured(i + 1, `target-${i}`));
  const repo = { ...repositories[0], repositoryLocales: configuredTargets };
  const sources = Array.from({ length: 1000 }, (_, i) => row(i + 1));
  const targets = sources.flatMap((source) =>
    configuredTargets.slice(0, 2).map(({ locale }) => ({
      ...source,
      localeId: locale.id,
      targetLocale: locale.bcp47Tag,
      target: 'Translation',
      tmTextUnitVariantId: source.tmTextUnitId * 100 + locale.id,
    })),
  );
  let scanRequests = 0,
    targetRequests = 0;
  mockReads((body) => {
    const offset = Number(body.offset),
      limit = Number(body.limit);
    if (body.tmTextUnitIds) {
      expect(body.statusFilter).toBe('TRANSLATED');
      targetRequests++;
      return targets.slice(offset, offset + limit);
    }
    expect(body.localeTags).toEqual(['en']);
    scanRequests++;
    return sources.slice(offset, offset + limit);
  });
  const result = await findSourceChanges({
    repositories: [repo],
    search: { sourceOnly: true, repositoryIds: [4], localeTags: [] },
    find: "'",
    replacement: '’',
    onProgress: vi.fn(),
  });
  expect([scanRequests, targetRequests]).toEqual([2, 3]);
  expect(result.strings).toHaveLength(1000);
  for (const item of [result.strings[0], result.strings[999]]) {
    expect(item.translations).toHaveLength(63);
    expect(item.translations.filter((t) => t.decision === 'REUSE')).toHaveLength(2);
  }
});

it('requires a fresh preview when the boundary row moves during a search', async () => {
  mockReads((body) =>
    body.offset === 0 ? Array.from({ length: 1000 }, (_, i) => row(i + 1)) : [row(1001)],
  );
  await expect(
    findSourceChanges({
      repositories,
      search: { repositoryIds: [4], localeTags: ['fr'] },
      find: "'",
      replacement: '’',
      onProgress: vi.fn(),
    }),
  ).rejects.toThrow('Search results changed');
});
