const GLOBAL_PATH = '/api/generation-excluded-locales';

function repositoryOverridePath(repositoryId: number) {
  return `/api/repositories/${repositoryId}/generation-excluded-locales/override`;
}

async function readExcludedLocales<T>(path: string): Promise<T> {
  const response = await fetch(path, { credentials: 'same-origin' });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to load generation settings');
  }
  return (await response.json()) as T;
}

async function writeExcludedLocales<T>(
  path: string,
  body: string[] | { overrideLocaleTags: string[] | null },
): Promise<T> {
  const response = await fetch(path, {
    method: 'PUT',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to save generation settings');
  }
  return (await response.json()) as T;
}

export function fetchGenerationExcludedLocales() {
  return readExcludedLocales<string[]>(GLOBAL_PATH);
}

export function updateGenerationExcludedLocales(localeTags: string[]) {
  return writeExcludedLocales<string[]>(GLOBAL_PATH, localeTags);
}

export type RepositoryGenerationExclusions = {
  globalLocaleTags: string[];
  overrideLocaleTags: string[] | null;
  effectiveLocaleTags: string[];
};

export function fetchRepositoryGenerationExclusions(repositoryId: number) {
  return readExcludedLocales<RepositoryGenerationExclusions>(repositoryOverridePath(repositoryId));
}

export function updateRepositoryGenerationExclusionOverride(
  repositoryId: number,
  overrideLocaleTags: string[] | null,
) {
  return writeExcludedLocales<RepositoryGenerationExclusions>(
    repositoryOverridePath(repositoryId),
    { overrideLocaleTags },
  );
}
