const GLOBAL_PATH = '/api/generation-excluded-locales';

function repositoryPath(repositoryId: number) {
  return `/api/repositories/${repositoryId}/generation-excluded-locales`;
}

async function readExcludedLocales(path: string): Promise<string[]> {
  const response = await fetch(path, { credentials: 'same-origin' });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to load generation settings');
  }
  return (await response.json()) as string[];
}

async function writeExcludedLocales(path: string, localeTags: string[]): Promise<string[]> {
  const response = await fetch(path, {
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

export function fetchGenerationExcludedLocales() {
  return readExcludedLocales(GLOBAL_PATH);
}

export function updateGenerationExcludedLocales(localeTags: string[]) {
  return writeExcludedLocales(GLOBAL_PATH, localeTags);
}

export function fetchRepositoryGenerationExcludedLocales(repositoryId: number) {
  return readExcludedLocales(repositoryPath(repositoryId));
}

export function updateRepositoryGenerationExcludedLocales(
  repositoryId: number,
  localeTags: string[],
) {
  return writeExcludedLocales(repositoryPath(repositoryId), localeTags);
}
