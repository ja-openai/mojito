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

export async function updateRepositoryTranslationContext(
  repositoryId: number,
  overrideMode: string | null,
): Promise<RepositoryTranslationContext> {
  const response = await fetch(`/api/repositories/${repositoryId}/translation-context`, {
    method: 'PUT',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ overrideMode }),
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

export async function updateRepositoryTargetLocales(
  repositoryId: number,
  localeTags: string[],
): Promise<RepositoryTargetLocales> {
  const response = await fetch(`/api/repositories/${repositoryId}/target-locales`, {
    method: 'PUT',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(localeTags),
  });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to save repository locales');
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
