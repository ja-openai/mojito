import type { ApiRepository } from '../../api/repositories';
import type { SourceChangeItem, SourceChangeTranslation } from '../../api/source-change-bundles';
import {
  type ApiTextUnit,
  fetchSourceTextUnit,
  searchTextUnits,
  type TextUnitSearchRequest,
} from '../../api/text-units';
import { sourceLocalesForSearch, workbenchSearchScopes } from '../workbench/workbench-helpers';
import { MAX_EXPORT_BATCH_SIZE } from '../workbench/workbench-import-export';

export function replaceLiteral(text: string, find: string, replacement: string) {
  const parts = text.split(find);
  if (text.length + (parts.length - 1) * (replacement.length - find.length) > 100_000)
    throw new Error('Replacement exceeds the text limit.');
  return parts.join(replacement);
}

function sourceItem(row: ApiTextUnit): SourceChangeItem {
  if (row.source == null || row.assetId == null || row.assetPath == null || !row.repositoryName)
    throw new Error('The source is missing its repository, asset or text.');
  return {
    itemId: `source:${row.tmTextUnitId}`,
    tmTextUnitId: row.tmTextUnitId,
    assetId: row.assetId,
    assetPath: row.assetPath,
    repositoryName: row.repositoryName,
    name: row.name,
    source: row.source,
    newSource: row.source,
    comment: row.comment ?? null,
    pluralForm: row.pluralForm ?? null,
    pluralFormOther: row.pluralFormOther ?? null,
    translations: [],
  };
}

async function* searchPages(request: TextUnitSearchRequest, signal?: AbortSignal) {
  let previous: ApiTextUnit | undefined;
  for (let offset = 0; ; offset += MAX_EXPORT_BATCH_SIZE - 1) {
    const page = await searchTextUnits(
      {
        ...request,
        offset,
        limit: MAX_EXPORT_BATCH_SIZE,
        orderedByTextUnitId: true,
      },
      signal,
    );
    // Restart if a concurrent edit moved the boundary since the previous page.
    if (
      previous &&
      (previous.tmTextUnitId !== page[0]?.tmTextUnitId ||
        previous.localeId !== page[0]?.localeId ||
        previous.assetTextUnitId !== page[0]?.assetTextUnitId)
    ) {
      throw new Error('Search results changed. Preview again.');
    }
    yield previous ? page.slice(1) : page;
    if (page.length < MAX_EXPORT_BATCH_SIZE) return;
    previous = page[page.length - 1];
  }
}

function translation(
  locale: string,
  localeId: number | null | undefined,
  row?: ApiTextUnit,
): SourceChangeTranslation {
  if (localeId == null) throw new Error(`Missing locale ID for ${locale}.`);
  const variant = row?.tmTextUnitVariantId != null;
  return {
    localeId,
    locale,
    tmTextUnitCurrentVariantId: row?.tmTextUnitCurrentVariantId ?? null,
    tmTextUnitVariantId: row?.tmTextUnitVariantId ?? null,
    target: row?.target ?? null,
    targetComment: row?.targetComment ?? null,
    status: variant ? (row?.status ?? null) : null,
    includedInLocalizedFile: variant && !!row?.includedInLocalizedFile,
    newTarget: row?.target ?? null,
    decision: variant ? 'REUSE' : 'SKIP',
  };
}

export async function loadSourceChangeItem(id: number) {
  const row = await fetchSourceTextUnit(id);
  const source = sourceItem(row);
  for await (const page of searchPages({
    repositoryIds: [],
    localeTags: [],
    tmTextUnitIds: [id],
    pluralFormFiltered: false,
  })) {
    for (const target of page) {
      if (target.targetLocale !== row.targetLocale)
        source.translations.push(translation(target.targetLocale, target.localeId, target));
    }
  }
  return source;
}

export async function findSourceChanges({
  search,
  repositories,
  find,
  replacement,
  signal,
  onProgress,
}: {
  search: TextUnitSearchRequest;
  repositories: ApiRepository[];
  find: string;
  replacement: string;
  signal?: AbortSignal;
  onProgress: (count: number) => void;
}) {
  const repositoryLocales = sourceLocalesForSearch(search, repositories);
  const byRepository = new Map(repositories.map((repository) => [repository.name, repository]));
  const seen = new Set<number>();
  const changed = new Map<number, SourceChangeItem>();
  for (const scope of workbenchSearchScopes(search, repositoryLocales)) {
    for await (const rows of searchPages(scope, signal)) {
      for (const row of rows) {
        if (seen.has(row.tmTextUnitId)) continue;
        seen.add(row.tmTextUnitId);
        if (!row.source?.includes(find)) continue;
        const source = sourceItem(row);
        source.newSource = replaceLiteral(source.source, find, replacement);
        changed.set(source.tmTextUnitId, source);
      }
      onProgress(seen.size);
    }
  }
  const ids = [...changed.keys()];
  for (let start = 0; start < ids.length; start += MAX_EXPORT_BATCH_SIZE) {
    const tmTextUnitIds = ids.slice(start, start + MAX_EXPORT_BATCH_SIZE);
    for await (const page of searchPages(
      {
        repositoryIds: [],
        localeTags: [],
        tmTextUnitIds,
        pluralFormFiltered: false,
        statusFilter: 'TRANSLATED',
      },
      signal,
    )) {
      for (const row of page) {
        const source = changed.get(row.tmTextUnitId)!;
        if (row.targetLocale !== byRepository.get(source.repositoryName)?.sourceLocale?.bcp47Tag)
          source.translations.push(translation(row.targetLocale, row.localeId, row));
      }
    }
  }
  const strings = Array.from(changed.values()).sort((a, b) => a.tmTextUnitId - b.tmTextUnitId);
  for (const source of strings) {
    const repository = byRepository.get(source.repositoryName);
    if (!repository?.sourceLocale || !repository.repositoryLocales)
      throw new Error(`Locale configuration unavailable for ${source.repositoryName}.`);
    // The batch copies populated translations. Show configured empty locales as skipped.
    const populated = new Set(source.translations.map((target) => target.locale));
    for (const { locale } of repository.repositoryLocales) {
      if (locale.bcp47Tag !== repository.sourceLocale.bcp47Tag && !populated.has(locale.bcp47Tag))
        source.translations.push(translation(locale.bcp47Tag, locale.id));
    }
    source.translations.sort((a, b) => a.locale.localeCompare(b.locale));
  }
  return { strings, scannedSources: seen.size, unchangedSources: seen.size - strings.length };
}
