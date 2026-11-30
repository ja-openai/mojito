import type { InfiniteData } from '@tanstack/react-query';

import type { ApiRepository } from '../../api/repositories';
import {
  type ApiTextUnit,
  getCanonicalTextSearch,
  type TextUnitSearchRequest,
} from '../../api/text-units';
import { normalizeMessageFormat } from '../../components/mf2/messageFormat';
import { WORKSET_SIZE_DEFAULT, WORKSET_SIZE_MIN } from './workbench-constants';
import type { WorkbenchRow } from './workbench-types';

export function sourceLocalesForSearch(
  request: TextUnitSearchRequest | null,
  repositories: ApiRepository[] | undefined,
) {
  if (!request?.sourceOnly) return undefined;
  return request.repositoryIds.map((id) => ({
    id,
    tag: repositories?.find((repo) => repo.id === id)?.sourceLocale?.bcp47Tag,
  }));
}

export function workbenchSearchScopes(
  request: TextUnitSearchRequest,
  sourceLocales: ReturnType<typeof sourceLocalesForSearch>,
) {
  if (!sourceLocales) return [request];
  const byLocale = new Map<string, number[]>();
  for (const { id, tag } of sourceLocales) {
    if (!tag) throw new Error(`Source locale unavailable for repository ${id}.`);
    const ids = byLocale.get(tag);
    if (ids) ids.push(id);
    else byLocale.set(tag, [id]);
  }
  return Array.from(byLocale, ([tag, repositoryIds]) => ({
    ...request,
    repositoryIds,
    localeTags: [tag],
  }));
}

export async function loadWorkbenchRows(
  request: TextUnitSearchRequest & { limit: number },
  sourceLocales: ReturnType<typeof sourceLocalesForSearch>,
  load: (request: TextUnitSearchRequest & { limit: number }) => Promise<ApiTextUnit[]>,
) {
  const scopes = workbenchSearchScopes(request, sourceLocales);
  if (scopes.length === 1) return load({ ...scopes[0], limit: request.limit });
  const offset = request.offset ?? 0;
  const pages = await Promise.all(
    scopes.map((scope) => load({ ...scope, offset: 0, limit: offset + request.limit })),
  );
  return pages
    .flat()
    .sort((a, b) => a.tmTextUnitId - b.tmTextUnitId)
    .slice(offset, offset + request.limit);
}

export const buildTextUnitDetailPath = (row: WorkbenchRow) => {
  const params = new URLSearchParams({ locale: row.locale });
  return `/text-units/${row.tmTextUnitId}?${params.toString()}`;
};

export const clampWorksetSize = (value: number) => {
  if (!Number.isFinite(value)) {
    return WORKSET_SIZE_DEFAULT;
  }
  return Math.max(WORKSET_SIZE_MIN, value);
};

function hasApiMessageFormat(textUnit: ApiTextUnit): boolean {
  return Object.prototype.hasOwnProperty.call(textUnit, 'messageFormat');
}

export function updateInfiniteData<T>(
  data: InfiniteData<T[], number> | undefined,
  updateItem: (item: T) => T,
): InfiniteData<T[], number> | undefined {
  if (!data) {
    return data;
  }
  return {
    pageParams: data.pageParams,
    pages: data.pages.map((page) => page.map(updateItem)),
  };
}

export function serializeSearchRequest(request: TextUnitSearchRequest): string {
  const canonicalTextSearch = getCanonicalTextSearch(request) ?? null;

  // Normalize array ordering so equality checks are stable.
  const normalized: TextUnitSearchRequest = {
    ...request,
    repositoryIds: [...request.repositoryIds].sort((a, b) => a - b),
    localeTags: [...request.localeTags].sort((a, b) => a.localeCompare(b)),
  };

  // Keep only the fields that affect search semantics and results.
  const stable = {
    sourceOnly: normalized.sourceOnly ?? false,
    repositoryIds: normalized.repositoryIds,
    localeTags: normalized.localeTags,
    textSearch: canonicalTextSearch,
    statusFilter: normalized.statusFilter ?? null,
    glossaryStatusFilter: normalized.glossaryStatusFilter ?? null,
    usedFilter: normalized.usedFilter ?? null,
    doNotTranslateFilter:
      typeof normalized.doNotTranslateFilter === 'boolean' ? normalized.doNotTranslateFilter : null,
    tmTextUnitCreatedBefore: normalized.tmTextUnitCreatedBefore ?? null,
    tmTextUnitCreatedAfter: normalized.tmTextUnitCreatedAfter ?? null,
    tmTextUnitVariantCreatedBefore: normalized.tmTextUnitVariantCreatedBefore ?? null,
    tmTextUnitVariantCreatedAfter: normalized.tmTextUnitVariantCreatedAfter ?? null,
    limit: normalized.limit ?? null,
    offset: normalized.offset ?? null,
  };

  return JSON.stringify(stable);
}

export function mapApiTextUnitToRow(
  textUnit: ApiTextUnit,
  canEditLocale?: (locale: string) => boolean,
): WorkbenchRow {
  const translation = textUnit.target ?? null;
  const locations =
    textUnit.assetTextUnitUsages
      ?.split(',')
      .map((value) => value.trim())
      .filter(Boolean) ?? [];
  return {
    id: `${textUnit.tmTextUnitId}:${textUnit.targetLocale}`,
    textUnitName: textUnit.name,
    repositoryName: textUnit.repositoryName ?? '',
    assetPath: textUnit.assetPath ?? null,
    locations,
    locale: textUnit.targetLocale,
    localeId: textUnit.localeId ?? null,
    source: textUnit.source ?? '',
    messageFormat: hasApiMessageFormat(textUnit)
      ? normalizeMessageFormat(textUnit.messageFormat)
      : undefined,
    translation,
    sourceCreatedDate: textUnit.tmTextUnitCreatedDate ?? null,
    translationCreatedDate: textUnit.createdDate ?? null,
    translationCreatedByUsername: textUnit.translationCreatedByUsername ?? null,
    // Untranslated entries don't have a meaningful status yet (legacy workbench semantics).
    status:
      translation === null ? '' : formatStatus(textUnit.status, textUnit.includedInLocalizedFile),
    comment: textUnit.comment ?? null,
    tmTextUnitId: textUnit.tmTextUnitId,
    tmTextUnitVariantId: textUnit.tmTextUnitVariantId ?? null,
    tmTextUnitCurrentVariantId: textUnit.tmTextUnitCurrentVariantId ?? null,
    isUsed: textUnit.used,
    doNotTranslate: textUnit.doNotTranslate,
    pluralForm: textUnit.pluralForm,
    canEdit: canEditLocale ? Boolean(canEditLocale(textUnit.targetLocale)) : true,
  };
}

export function formatStatus(status?: string | null, includedInLocalizedFile?: boolean) {
  if (includedInLocalizedFile === false) {
    return 'Rejected';
  }

  if (!status) {
    return 'To translate';
  }

  switch (status) {
    case 'APPROVED':
      return 'Accepted';
    case 'REVIEW_NEEDED':
      return 'To review';
    case 'TRANSLATION_NEEDED':
      return 'To translate';
    default:
      // Defensive fallback: backend can evolve, but we still want a stable UI label.
      return 'To translate';
  }
}

export function mapUiStatusToApi(
  status: string,
): { status: ApiTextUnit['status']; includedInLocalizedFile: boolean } | null {
  switch (status) {
    case 'Accepted':
      return { status: 'APPROVED', includedInLocalizedFile: true };
    case 'To review':
      return { status: 'REVIEW_NEEDED', includedInLocalizedFile: true };
    case 'To translate':
      return { status: 'TRANSLATION_NEEDED', includedInLocalizedFile: true };
    case 'Rejected':
      // "Rejected" is represented as excluded from localized files, regardless of variant status.
      return { status: 'TRANSLATION_NEEDED', includedInLocalizedFile: false };
    default:
      return null;
  }
}
