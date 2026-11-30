import {
  type ApiTextUnitStatus,
  buildSearchBody,
  type TextUnitSearchRequest,
  type TranslationUpdatePolicy,
} from './text-units';

export type SourceChangeDecision = 'REUSE' | 'REPLACE' | 'SKIP';
export type SourceChangeStatusPolicy = 'KEEP' | 'NEEDS_REVIEW' | 'ACCEPTED';
export type SourceChangeExistingTranslationPolicy = 'KEEP_EXISTING' | 'OVERWRITE';

export type SourceChangeTranslation = {
  localeId: number;
  locale: string;
  tmTextUnitCurrentVariantId: number | null;
  tmTextUnitVariantId: number | null;
  target: string | null;
  targetComment: string | null;
  status: ApiTextUnitStatus | null;
  includedInLocalizedFile: boolean;
  updatePolicy: TranslationUpdatePolicy;
  newTarget: string | null;
  decision: SourceChangeDecision;
  statusPolicy?: SourceChangeStatusPolicy | null;
};

export type SourceChangeBundle = {
  itemId: string;
  tmTextUnitId: number;
  assetId: number;
  assetPath: string;
  repositoryName: string;
  name: string;
  source: string;
  comment: string | null;
  pluralForm: string | null;
  pluralFormOther: string | null;
  newSource: string;
  existingTranslationPolicy?: SourceChangeExistingTranslationPolicy;
  destinationFingerprint?: string | null;
  translations: SourceChangeTranslation[];
};

export type SourceChangeReviewOptions = {
  name: string;
  locales?: string[];
  teamId?: number | null;
  dueDate?: string | null;
  assignTranslator?: boolean;
};

export type SourceChangeImport = {
  importId: string;
  dryRun: boolean;
  strings: SourceChangeBundle[];
  reviewProject: SourceChangeReviewOptions | null;
};

export type SourceChangeTranslationResult = {
  localeId: number;
  locale: string;
  tmTextUnitId: number | null;
  tmTextUnitVariantId: number | null;
  action: SourceChangeDecision;
  target: string | null;
  status: ApiTextUnitStatus | null;
  includedInLocalizedFile: boolean;
  integrityError?: string | null;
  outcome?: 'KEPT' | 'ADDED' | 'REPLACED' | 'SKIPPED';
  existingTarget?: string | null;
  existingStatus?: ApiTextUnitStatus | null;
  existingIncludedInLocalizedFile?: boolean | null;
  existingUpdatePolicy?: TranslationUpdatePolicy | null;
  updatePolicy?: TranslationUpdatePolicy;
};

export type SourceChangeResult = {
  importId: string;
  dryRun: boolean;
  strings: Array<{
    itemId: string;
    tmTextUnitId: number;
    newTmTextUnitId: number | null;
    destinationFingerprint?: string | null;
    destinationActive?: boolean;
    status: 'PREVIEWED' | 'APPLIED' | 'REPLAYED' | 'CONFLICT' | 'INVALID';
    translations: SourceChangeTranslationResult[];
    error: string | null;
  }>;
  reviewProject: {
    status: 'NONE' | 'PREVIEWED' | 'CREATED' | 'SKIPPED' | 'FAILED';
    projectIds: number[];
    error: string | null;
  };
};

async function post<T>(path: string, payload: unknown, signal?: AbortSignal): Promise<T> {
  const response = await fetch(`/api/source-change-bundles/${path}`, {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
    body: JSON.stringify(payload),
    signal,
  });
  if (!response.ok) {
    const text = await response.text().catch(() => '');
    let message = text;
    try {
      const body = JSON.parse(text) as { message?: string; error?: string };
      message = body.message || body.error || text;
    } catch {
      // Plain-text errors are also returned by the server.
    }
    throw new Error(message || `Source change request failed (${response.status})`);
  }
  return response.json() as Promise<T>;
}

export function exportSourceChangeBundle(request: {
  tmTextUnitIds: number[];
  locales?: string[];
}): Promise<SourceChangeImport> {
  return post('export', request);
}

export function saveSourceChangeBundle(
  request: SourceChangeImport,
  options?: { signal?: AbortSignal },
): Promise<SourceChangeResult> {
  // Apply must finish so callers can retain its receipt and retry an uncertain response safely.
  return post('save', request, request.dryRun ? options?.signal : undefined);
}

export type SourceChangeSearchExportRequest = {
  search: TextUnitSearchRequest;
  find: string;
  replacement: string;
  locales?: string[];
  importId?: string;
  cursor?: string;
};

export type SourceChangeSearchExportResult = {
  bundle: SourceChangeImport;
  nextCursor: string | null;
  scannedSources: number;
  unchangedSources: number;
};

export type SourceChangeReviewResult = SourceChangeResult['reviewProject'];

export function exportSourceChangeSearch(
  request: SourceChangeSearchExportRequest,
  options?: { signal?: AbortSignal },
): Promise<SourceChangeSearchExportResult> {
  return post(
    'search-export',
    { ...request, search: buildSearchBody(request.search) },
    options?.signal,
  );
}

export function finalizeSourceChangeReview(request: {
  importId: string;
  itemIds: string[];
  reviewProject: SourceChangeReviewOptions;
  dryRun: boolean;
}): Promise<SourceChangeReviewResult> {
  return post('finalize-review', request);
}
