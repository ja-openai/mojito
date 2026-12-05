export type GlobalRepositoryLocaleSettings = {
  targetLocaleTags?: string[];
  generationExcludedLocaleTags?: string[];
};

export async function updateGlobalRepositoryLocaleSettings(
  changes: GlobalRepositoryLocaleSettings,
): Promise<GlobalRepositoryLocaleSettings> {
  const response = await fetch('/api/global-settings/repository-locales', {
    method: 'PATCH',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(changes),
  });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to save global repository settings');
  }
  return (await response.json()) as GlobalRepositoryLocaleSettings;
}

export type RepositoryTargetLocales = {
  sourceLocaleTag: string;
  targetLocaleTags: string[];
  globalLocaleTags: string[];
  overrideLocaleTags: string[] | null;
};

export type RepositoryTranslationContextMode = 'USAGES' | 'ASSET' | 'ID_PREFIX' | 'NONE';
export type RepositoryRecommendationMode = 'AUTO' | 'AUTO_WITH_HINT' | 'MANUAL';
export type RepositoryModeSelection = 'INHERIT' | RepositoryRecommendationMode;

export type RepositoryTranslationContextUpdate = {
  overrideMode: RepositoryTranslationContextMode | null;
  recommendationMode: RepositoryModeSelection;
  configuredTranslateType: string | null;
  configuredRelatedStringsType: RepositoryTranslationContextMode | null;
};

export type RepositoryTranslationContext = RepositoryTranslationContextUpdate & {
  defaultRecommendationMode?: RepositoryRecommendationMode;
  effectiveRecommendationMode?: RepositoryRecommendationMode;
  defaultMode: RepositoryTranslationContextMode;
  effectiveTranslateType: string;
  effectiveRelatedStringsType: RepositoryTranslationContextMode;
  recommendationStatus: 'CONFIDENT' | 'INCONCLUSIVE' | null;
  recommendedRelatedStringsType: RepositoryTranslationContextMode | null;
  recommendedTranslateType: string | null;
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

export async function updateRepositoryTranslationContext(
  repositoryId: number,
  settings: RepositoryTranslationContextUpdate,
): Promise<RepositoryTranslationContext> {
  const response = await fetch(`/api/repositories/${repositoryId}/translation-context`, {
    method: 'PUT',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(settings),
  });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to save repository translation context');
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

export async function updateRepositoryTargetLocaleOverride(
  repositoryId: number,
  overrideLocaleTags: string[] | null,
): Promise<RepositoryTargetLocales> {
  const response = await fetch(`/api/repositories/${repositoryId}/target-locales/override`, {
    method: 'PUT',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ overrideLocaleTags }),
  });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to save repository locale override');
  }
  return (await response.json()) as RepositoryTargetLocales;
}
