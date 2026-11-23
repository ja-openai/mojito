export async function fetchGlobalTranslationLocales(): Promise<string[]> {
  const response = await fetch('/api/translation-locales', {
    credentials: 'same-origin',
  });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to load global translation locales');
  }
  return (await response.json()) as string[];
}

export async function updateGlobalTranslationLocales(localeTags: string[]): Promise<string[]> {
  const response = await fetch('/api/translation-locales', {
    method: 'PUT',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(localeTags),
  });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to save global translation locales');
  }
  return (await response.json()) as string[];
}

export type ApplyGlobalTranslationLocalesResult = {
  repositoryIds: number[];
  globalLocaleTags: string[];
};

export async function applyGlobalTranslationLocales(
  repositoryIds: number[],
): Promise<ApplyGlobalTranslationLocalesResult> {
  const response = await fetch('/api/translation-locales/apply', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ repositoryIds }),
  });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to apply global translation locales');
  }
  return (await response.json()) as ApplyGlobalTranslationLocalesResult;
}
