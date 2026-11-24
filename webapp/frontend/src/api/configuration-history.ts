import type { RepositoryTranslationContextMode } from './repository-settings';

export type HistoryScope = number | 'generation' | 'translation';
export type SettingsSnapshot = {
  targetLocaleTags?: string[] | null;
  contextMode?: RepositoryTranslationContextMode | null;
  generationExcludedLocaleTags?: string[] | null;
};
export type ConfigurationHistoryItem = {
  id: number;
  createdDate: string;
  before: SettingsSnapshot;
  after: SettingsSnapshot;
};
type ConfigurationHistoryPage = {
  items: ConfigurationHistoryItem[];
  nextBeforeId: number | null;
};

export const configurationHistoryQueryKey = (scope: HistoryScope) =>
  typeof scope === 'number'
    ? ['configuration-history', 'repository', scope]
    : ['configuration-history', scope];

export async function fetchConfigurationHistory(
  scope: HistoryScope,
  beforeId?: number,
): Promise<ConfigurationHistoryPage> {
  const path =
    typeof scope === 'number'
      ? `/api/repositories/${scope}/settings/history`
      : scope === 'generation'
        ? '/api/generation-excluded-locales/history'
        : '/api/translation-locales/history';
  const response = await fetch(beforeId === undefined ? path : `${path}?beforeId=${beforeId}`, {
    credentials: 'same-origin',
  });
  if (!response.ok) {
    throw new Error((await response.text()) || 'Failed to load configuration history');
  }
  return (await response.json()) as ConfigurationHistoryPage;
}
