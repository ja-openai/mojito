import type { IntegrityCheckerRule } from './integrity-checker-configurations';
import type { RepositoryTranslationContextMode } from './repository-settings';

export type HistoryScope =
  | number
  | 'generation'
  | 'translation'
  | { integrityConfigurationId: number };
export type SettingsSnapshot = {
  targetLocaleTags?: string[] | null;
  contextMode?: RepositoryTranslationContextMode | null;
  generationExcludedLocaleTags?: string[] | null;
  integrityConfigurationId?: number | null;
  name?: string;
  rules?: IntegrityCheckerRule[];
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

function historyPath(scope: HistoryScope) {
  if (typeof scope === 'object')
    return `/api/integrity-checker-configurations/${scope.integrityConfigurationId}/history`;
  if (typeof scope === 'number') return `/api/repositories/${scope}/settings/history`;
  return scope === 'generation'
    ? '/api/generation-excluded-locales/history'
    : '/api/translation-locales/history';
}

export async function fetchConfigurationHistory(
  scope: HistoryScope,
  beforeId?: number,
): Promise<ConfigurationHistoryPage> {
  const path = historyPath(scope);
  const response = await fetch(beforeId === undefined ? path : `${path}?beforeId=${beforeId}`, {
    credentials: 'same-origin',
  });
  if (!response.ok) {
    throw new Error((await response.text()) || 'Failed to load configuration history');
  }
  return (await response.json()) as ConfigurationHistoryPage;
}
