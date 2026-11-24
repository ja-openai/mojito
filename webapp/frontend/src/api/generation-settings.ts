const PATH = '/api/generation-excluded-locales';

export type RepositoryGenerationExclusions = {
  globalLocaleTags: string[];
  overrideLocaleTags: string[] | null;
  effectiveLocaleTags: string[];
};

export async function fetchRepositoryGenerationExclusions(
  repositoryId: number,
): Promise<RepositoryGenerationExclusions> {
  const response = await fetch(
    `/api/repositories/${repositoryId}/generation-excluded-locales/settings`,
    {
      credentials: 'same-origin',
    },
  );
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to load repository generation settings');
  }
  return (await response.json()) as RepositoryGenerationExclusions;
}

export async function fetchGenerationExcludedLocales(): Promise<string[]> {
  const response = await fetch(PATH, { credentials: 'same-origin' });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to load generation settings');
  }
  return (await response.json()) as string[];
}

export async function updateGenerationExcludedLocales(localeTags: string[]): Promise<string[]> {
  const response = await fetch(PATH, {
    method: 'PUT',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(localeTags),
  });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to save generation settings');
  }
  return (await response.json()) as string[];
}
