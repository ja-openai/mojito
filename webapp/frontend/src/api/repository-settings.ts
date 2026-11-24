import type { RepositoryGenerationExclusions } from './generation-settings';
import type { RepositoryIntegrityCheckers } from './integrity-checker-configurations';

export type RepositorySettings = {
  targetLocales: RepositoryTargetLocales;
  translationContext: RepositoryTranslationContext;
  generationExclusions: RepositoryGenerationExclusions;
  integrityCheckers: RepositoryIntegrityCheckers;
};

export type RepositorySettingsUpdate = {
  targetLocaleTags: string[] | null;
  contextMode: string | null;
  generationExcludedLocaleTags: string[] | null;
  integrityCheckers?: { configurationId: number | null };
};

export async function updateRepositorySettings(
  repositoryId: number,
  settings: RepositorySettingsUpdate,
): Promise<RepositorySettings> {
  const response = await fetch(`/api/repositories/${repositoryId}/settings`, {
    method: 'PUT',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(settings),
  });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to save repository settings');
  }
  return (await response.json()) as RepositorySettings;
}

export type RepositoryTargetLocales = {
  sourceLocaleTag: string;
  targetLocaleTags: string[];
  globalLocaleTags: string[];
  overrideLocaleTags: string[] | null;
};

export type RepositoryTranslationContext = {
  overrideMode: string | null;
  fallbackMode: string;
  fallbackSource: 'DEPLOYMENT' | 'DEFAULT';
  effectiveMode: string;
  effectiveSource: 'REPOSITORY' | 'DEPLOYMENT' | 'DEFAULT';
};

export async function fetchRepositoryTranslationContext(
  repositoryId: number,
): Promise<RepositoryTranslationContext> {
  const response = await fetch(`/api/repositories/${repositoryId}/translation-context`, {
    credentials: 'same-origin',
  });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to load repository translation context');
  }
  return (await response.json()) as RepositoryTranslationContext;
}

export async function fetchRepositoryTargetLocales(
  repositoryId: number,
): Promise<RepositoryTargetLocales> {
  const response = await fetch(`/api/repositories/${repositoryId}/target-locales`, {
    credentials: 'same-origin',
  });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to load repository locales');
  }
  return (await response.json()) as RepositoryTargetLocales;
}
