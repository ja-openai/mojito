import type { ApiTextUnitStatus } from './text-units';

export type SourceChangeDecision = 'REUSE' | 'REPLACE' | 'SKIP';
export type SourceChangeStatusPolicy = 'KEEP' | 'NEEDS_REVIEW' | 'ACCEPTED';

export type SourceChangeTranslation = {
  localeId: number;
  locale: string;
  tmTextUnitCurrentVariantId: number | null;
  tmTextUnitVariantId: number | null;
  target: string | null;
  targetComment: string | null;
  status: ApiTextUnitStatus | null;
  includedInLocalizedFile: boolean;
  newTarget: string | null;
  decision: SourceChangeDecision;
  statusPolicy?: SourceChangeStatusPolicy | null;
};

export type SourceChangeItem = {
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
  translations: SourceChangeTranslation[];
};

export type SourceChangeBundle = {
  importId: string;
  dryRun: boolean;
  strings: SourceChangeItem[];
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
  outcome?: 'KEPT' | 'ADDED' | 'SKIPPED';
};

export type SourceChangeItemResult = {
  itemId: string;
  tmTextUnitId: number;
  newTmTextUnitId: number | null;
  status: 'PREVIEWED' | 'APPLIED' | 'REPLAYED' | 'CONFLICT' | 'INVALID';
  translations: SourceChangeTranslationResult[];
  error: string | null;
};

export type SourceChangeSaveResult = {
  importId: string;
  dryRun: boolean;
  strings: SourceChangeItemResult[];
};

export async function saveSourceChangeBundle(
  payload: SourceChangeBundle,
  options?: { signal?: AbortSignal },
): Promise<SourceChangeSaveResult> {
  const response = await fetch('/api/source-change-bundles/save', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
    body: JSON.stringify(payload),
    signal: payload.dryRun ? options?.signal : undefined,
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
  return response.json() as Promise<SourceChangeSaveResult>;
}
