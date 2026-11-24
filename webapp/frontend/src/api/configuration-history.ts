export type ConfigurationHistoryItem = {
  id: number;
  createdDate: string;
  createdBy: string | null;
  action: string;
  before: Record<string, unknown>;
  after: Record<string, unknown>;
};

export type ConfigurationHistoryPage = {
  items: ConfigurationHistoryItem[];
  nextBeforeId: number | null;
};

export const configurationHistoryQueryKey = (repositoryId?: number) =>
  repositoryId === undefined
    ? ['configuration-history', 'translation-locales']
    : ['configuration-history', 'repository', repositoryId];

export async function fetchConfigurationHistory(
  repositoryId?: number,
  beforeId?: number,
): Promise<ConfigurationHistoryPage> {
  const path =
    repositoryId === undefined
      ? '/api/translation-locales/history'
      : `/api/repositories/${repositoryId}/settings/history`;
  return fetchHistoryPage(path, beforeId);
}

export const integrityConfigurationHistoryQueryKey = (configurationId: number) => [
  'configuration-history',
  'integrity-configuration',
  configurationId,
];

export async function fetchIntegrityConfigurationHistory(
  configurationId: number,
  beforeId?: number,
): Promise<ConfigurationHistoryPage> {
  return fetchHistoryPage(
    `/api/integrity-checker-configurations/${configurationId}/history`,
    beforeId,
  );
}

async function fetchHistoryPage(
  path: string,
  beforeId?: number,
): Promise<ConfigurationHistoryPage> {
  const response = await fetch(`${path}${beforeId === undefined ? '' : `?beforeId=${beforeId}`}`, {
    credentials: 'same-origin',
  });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Failed to load configuration history');
  }
  return (await response.json()) as ConfigurationHistoryPage;
}
