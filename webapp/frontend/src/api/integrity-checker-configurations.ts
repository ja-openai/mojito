export type IntegrityCheckerRule = {
  assetExtension: string;
  integrityCheckerType: string;
};

export type IntegrityCheckerConfigurationUpdate = {
  name: string;
  rules: IntegrityCheckerRule[];
};

export type IntegrityCheckerConfiguration = IntegrityCheckerConfigurationUpdate & {
  id: number;
  repositoryIds: number[];
};

export type IntegrityCheckerConfigurationsResponse = {
  configurations: IntegrityCheckerConfiguration[];
  checkerTypes: string[];
};

export type RepositoryIntegrityCheckers = {
  configurationId: number | null;
  configurationName: string | null;
  localRules: IntegrityCheckerRule[];
  effectiveRules: IntegrityCheckerRule[];
};

export const INTEGRITY_CONFIGURATIONS_QUERY_KEY = ['integrity-checker-configurations'] as const;

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(path, { credentials: 'same-origin', ...init });
  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Could not load or save integrity checker settings');
  }
  return (await response.json()) as T;
}

export function fetchIntegrityCheckerConfigurations(): Promise<IntegrityCheckerConfigurationsResponse> {
  return request('/api/integrity-checker-configurations');
}

export function saveIntegrityCheckerConfiguration({
  id,
  ...values
}: IntegrityCheckerConfigurationUpdate & { id?: number }): Promise<IntegrityCheckerConfiguration> {
  return request(`/api/integrity-checker-configurations${id === undefined ? '' : `/${id}`}`, {
    method: id === undefined ? 'POST' : 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(values),
  });
}

export function fetchRepositoryIntegrityCheckers(
  repositoryId: number,
): Promise<RepositoryIntegrityCheckers> {
  return request(`/api/repositories/${repositoryId}/integrity-checkers`);
}

export function updateRepositoryIntegrityCheckers(
  repositoryId: number,
  configurationId: number | null,
): Promise<RepositoryIntegrityCheckers> {
  return request(`/api/repositories/${repositoryId}/integrity-checkers`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ configurationId }),
  });
}
