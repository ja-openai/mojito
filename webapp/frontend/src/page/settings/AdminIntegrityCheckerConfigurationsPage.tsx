import './settings-page.css';

import { useMutation, useMutationState, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef } from 'react';
import { Link, Navigate, useLocation, useNavigate, useParams } from 'react-router-dom';

import { configurationHistoryQueryKey } from '../../api/configuration-history';
import {
  fetchIntegrityCheckerConfigurations,
  INTEGRITY_CONFIGURATIONS_QUERY_KEY,
  type IntegrityCheckerConfiguration,
  type IntegrityCheckerConfigurationsResponse,
  type IntegrityCheckerConfigurationUpdate,
  type IntegrityCheckerRule,
  saveIntegrityCheckerConfiguration,
} from '../../api/integrity-checker-configurations';
import { SingleSelectDropdown } from '../../components/SingleSelectDropdown';
import { REPOSITORIES_QUERY_KEY, useRepositories } from '../../hooks/useRepositories';
import { useUser } from '../../hooks/useUser';
import { ConfigurationHistory } from './ConfigurationHistory';
import { SettingsActionsFooter } from './SettingsActionsFooter';
import { SettingsSubpageHeader } from './SettingsSubpageHeader';
import { useIntegrityConfigurationDraft } from './useIntegrityConfigurationDraft';

const CONFIGURATIONS_PATH = '/settings/system/integrity-checkers';
const REPOSITORY_SETTINGS_PATH = '/settings/system/repositories';
const repositoryBreadcrumbs = [
  { label: 'System settings', to: '/settings/system' },
  { label: 'Repository settings', to: REPOSITORY_SETTINGS_PATH },
];
const checkerBreadcrumbs = [
  ...repositoryBreadcrumbs,
  { label: 'Integrity checker configurations', to: CONFIGURATIONS_PATH },
];

const EMPTY: IntegrityCheckerConfigurationUpdate = { name: '', rules: [] };

function getValidationError({ name, rules }: IntegrityCheckerConfigurationUpdate) {
  if (!name.trim()) return 'Enter a configuration name.';
  const index = rules.findIndex((rule) => !rule.integrityCheckerType);
  if (index !== -1) return `Choose a checker for rule ${index + 1} or remove that rule.`;
}

function sameConfiguration(
  left: IntegrityCheckerConfigurationUpdate,
  right: IntegrityCheckerConfigurationUpdate,
) {
  const rulesKey = (values: IntegrityCheckerConfigurationUpdate) =>
    values.rules
      .map((rule) => `${rule.assetExtension}\u0000${rule.integrityCheckerType}`)
      .sort()
      .join('\u0001');
  return left.name === right.name && rulesKey(left) === rulesKey(right);
}

function useIntegrityConfigurations() {
  return useQuery({
    queryKey: INTEGRITY_CONFIGURATIONS_QUERY_KEY,
    queryFn: fetchIntegrityCheckerConfigurations,
    staleTime: 30_000,
  });
}

function ConfigurationLoadStatus({
  query,
}: {
  query: ReturnType<typeof useIntegrityConfigurations>;
}) {
  if (query.isLoading)
    return (
      <p className="settings-hint" role="status">
        Loading configurations…
      </p>
    );
  if (!query.isError) return null;
  return (
    <div className="settings-field">
      <p role="alert" className="settings-hint is-error">
        {query.error.message}
      </p>
      <button
        type="button"
        className="settings-button settings-button--ghost"
        onClick={() => void query.refetch()}
        disabled={query.isFetching}
      >
        Retry configurations
      </button>
    </div>
  );
}

export function AdminIntegrityCheckerConfigurationsPage() {
  const user = useUser();
  if (user.role !== 'ROLE_ADMIN') return <Navigate to="/settings/me" replace />;
  return <IntegrityConfigurationsList />;
}

function IntegrityConfigurationsList() {
  const settings = useIntegrityConfigurations();
  return (
    <div className="settings-subpage settings-editor settings-integrity-page">
      <SettingsSubpageHeader
        backTo={REPOSITORY_SETTINGS_PATH}
        backLabel="Back to repository settings"
        breadcrumbs={repositoryBreadcrumbs}
        title="Integrity checker configurations"
      />
      <div className="settings-editor__scroll">
        <div className="settings-page">
          <div className="settings-integrity-toolbar">
            <p className="settings-page__hint">
              Choose a configuration to edit its rules and see which repositories use it.
            </p>
            <Link
              to={`${CONFIGURATIONS_PATH}/new`}
              className="settings-button settings-button--primary"
            >
              New configuration
            </Link>
          </div>
          <ConfigurationLoadStatus query={settings} />
          {settings.data && !settings.isError ? (
            settings.data.configurations.length ? (
              <div className="settings-table-wrapper">
                <table
                  className="settings-table settings-integrity-configurations"
                  aria-label="Integrity checker configurations"
                >
                  <thead>
                    <tr>
                      <th scope="col">Name</th>
                      <th scope="col">Extensions</th>
                      <th scope="col">Rules</th>
                      <th scope="col">Repositories</th>
                    </tr>
                  </thead>
                  <tbody>
                    {settings.data.configurations.map((configuration) => (
                      <tr key={configuration.id}>
                        <td>
                          <Link to={`${CONFIGURATIONS_PATH}/${configuration.id}`}>
                            {configuration.name}
                          </Link>
                        </td>
                        <td>
                          {[
                            ...new Set(
                              configuration.rules.map(
                                (rule) => rule.assetExtension || '(no extension)',
                              ),
                            ),
                          ]
                            .sort()
                            .join(', ') || '—'}
                        </td>
                        <td>{configuration.rules.length}</td>
                        <td>{configuration.repositoryIds.length}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            ) : (
              <p className="settings-hint">No configurations yet.</p>
            )
          ) : null}
        </div>
      </div>
    </div>
  );
}

export function AdminIntegrityCheckerConfigurationEditPage() {
  const user = useUser();
  const { configurationId } = useParams();
  if (user.role !== 'ROLE_ADMIN') return <Navigate to="/settings/me" replace />;
  return (
    <IntegrityConfigurationEditor
      key={configurationId ?? 'new'}
      configurationId={configurationId}
    />
  );
}

function IntegrityConfigurationEditor({ configurationId }: { configurationId?: string }) {
  const queryClient = useQueryClient();
  const settings = useIntegrityConfigurations();
  const navigate = useNavigate();
  const location = useLocation();
  const navigationState = location.state as { configurationSaved?: boolean } | null;
  const isNew = configurationId === undefined;
  const id =
    configurationId &&
    /^[1-9]\d*$/.test(configurationId) &&
    Number.isSafeInteger(Number(configurationId))
      ? Number(configurationId)
      : null;
  const draftKey = configurationId ?? 'new';
  const { draft, setDraft } = useIntegrityConfigurationDraft(draftKey);
  const saved = settings.data?.configurations.find((configuration) => configuration.id === id);
  const values = draft ?? saved ?? EMPTY;
  const dirty = !sameConfiguration(values, saved ?? EMPTY);
  const saves = useMutationState({
    filters: { mutationKey: ['save-integrity-configuration', draftKey] },
    select: (mutation) => mutation.state,
  });
  const latestSave = saves[saves.length - 1];
  const pending = latestSave?.status === 'pending';
  const watchedCreation = useRef(false);
  useEffect(() => {
    if (!isNew) return;
    if (latestSave?.status === 'pending') {
      watchedCreation.current = true;
    } else if (latestSave?.status === 'success' && watchedCreation.current) {
      watchedCreation.current = false;
      const configuration = latestSave.data as IntegrityCheckerConfiguration;
      void navigate(`${CONFIGURATIONS_PATH}/${configuration.id}`, {
        replace: true,
        state: { configurationSaved: true },
      });
    }
  }, [isNew, latestSave, navigate]);
  const save = useMutation({
    mutationKey: ['save-integrity-configuration', draftKey],
    mutationFn: saveIntegrityCheckerConfiguration,
    onSuccess: async (configuration) => {
      await queryClient.cancelQueries({ queryKey: INTEGRITY_CONFIGURATIONS_QUERY_KEY });
      queryClient.setQueryData<IntegrityCheckerConfigurationsResponse>(
        INTEGRITY_CONFIGURATIONS_QUERY_KEY,
        (previous) =>
          previous
            ? {
                ...previous,
                configurations: [
                  ...previous.configurations.filter((item) => item.id !== configuration.id),
                  configuration,
                ].sort((a, b) => a.name.localeCompare(b.name)),
              }
            : previous,
      );
      setDraft(null);
      void queryClient.invalidateQueries({ queryKey: ['repository-integrity-checkers'] });
      if (configuration.repositoryIds.length) {
        void queryClient.invalidateQueries({ queryKey: REPOSITORIES_QUERY_KEY });
      }
      void queryClient.invalidateQueries({
        queryKey: configurationHistoryQueryKey({ integrityConfigurationId: configuration.id }),
      });
    },
  });
  const disabled = !settings.data || settings.isError || pending;
  const validationError = getValidationError(values);
  const beforeNavigate = () => {
    if (pending || (dirty && !window.confirm('Discard unsaved changes to this configuration?')))
      return false;
    setDraft(null);
    return true;
  };
  const change = (patch: Partial<IntegrityCheckerConfigurationUpdate>) => {
    const next = { name: values.name, rules: values.rules, ...patch };
    setDraft(sameConfiguration(next, saved ?? EMPTY) ? null : next);
    save.reset();
  };
  const changeRule = (index: number, patch: Partial<IntegrityCheckerRule>) =>
    change({ rules: values.rules.map((rule, i) => (i === index ? { ...rule, ...patch } : rule)) });
  const ready = settings.data && !settings.isError && (isNew || saved);
  const repositoryCount = saved?.repositoryIds.length ?? 0;

  return (
    <div className="settings-subpage settings-editor settings-integrity-page">
      <SettingsSubpageHeader
        backTo={CONFIGURATIONS_PATH}
        backLabel="Back to configurations"
        beforeNavigate={beforeNavigate}
        breadcrumbs={checkerBreadcrumbs}
        title={isNew ? 'New configuration' : (saved?.name ?? 'Configuration')}
        rightContent={
          saved ? (
            <ConfigurationHistory
              key={saved.id}
              scope={{ integrityConfigurationId: saved.id }}
              currentValues={{ name: values.name, rules: values.rules }}
              onRestore={({ name, rules }) =>
                change({
                  name: name ?? values.name,
                  rules: rules ?? values.rules,
                })
              }
              restoreDisabled={disabled}
            />
          ) : undefined
        }
      />
      <div className="settings-editor__scroll">
        <div className="settings-page">
          <ConfigurationLoadStatus query={settings} />
          {settings.data && !settings.isError && !isNew && !saved ? (
            <p className="settings-hint" role="alert">
              Configuration not found.
            </p>
          ) : null}
          {ready ? (
            <>
              {!isNew ? (
                <section className="settings-card" aria-labelledby="integrity-impact-title">
                  <div className="settings-card__header">
                    <h2 id="integrity-impact-title">Repositories using this configuration</h2>
                  </div>
                  <p className="settings-hint">
                    {repositoryCount > 0
                      ? 'These repositories will use the saved rules on their next integrity check.'
                      : 'No repositories use this configuration yet.'}
                  </p>
                  {saved && repositoryCount > 0 && (
                    <AffectedRepositories ids={saved.repositoryIds} />
                  )}
                </section>
              ) : null}
              <section className="settings-card" aria-label="Configuration settings">
                <label className="settings-field">
                  <span className="settings-field__label">Name</span>
                  <input
                    className="settings-input"
                    value={values.name}
                    maxLength={120}
                    placeholder="Shared JSON checks"
                    onChange={(event) => change({ name: event.target.value })}
                    disabled={disabled}
                  />
                </label>
                <p className="settings-hint">
                  Enter the last file extension without a dot. Matching is case-sensitive. Leave the
                  extension blank for files without one.
                </p>
                {values.rules.length === 0 ? (
                  <p className="settings-hint">
                    An empty configuration runs zero checks in every repository that selects it.
                  </p>
                ) : null}
                {values.rules.length > 0 ? (
                  <div className="settings-integrity-rule-table-wrapper">
                    <table
                      className="settings-table settings-integrity-rule-table"
                      aria-label="Checker rules"
                    >
                      <thead>
                        <tr>
                          <th scope="col">Extension</th>
                          <th scope="col">Checker</th>
                          <th scope="col">Actions</th>
                        </tr>
                      </thead>
                      <tbody>
                        {values.rules.map((rule, index) => (
                          <tr key={index}>
                            <td>
                              <input
                                className="settings-input"
                                aria-label={`Asset extension ${index + 1}`}
                                value={rule.assetExtension}
                                placeholder="No extension"
                                disabled={disabled}
                                onChange={(event) =>
                                  changeRule(index, { assetExtension: event.target.value })
                                }
                              />
                            </td>
                            <td>
                              <SingleSelectDropdown
                                label="Checker"
                                placeholder="Choose a checker"
                                buttonAriaLabel={`Checker ${index + 1}`}
                                value={rule.integrityCheckerType || null}
                                options={(settings.data?.checkerTypes ?? []).map((type) => ({
                                  value: type,
                                  label: type,
                                }))}
                                onChange={(type) =>
                                  changeRule(index, { integrityCheckerType: type ?? '' })
                                }
                                disabled={disabled}
                              />
                            </td>
                            <td>
                              <button
                                className="settings-button settings-button--ghost"
                                type="button"
                                aria-label={`Remove rule ${index + 1}`}
                                onClick={() =>
                                  change({ rules: values.rules.filter((_, i) => i !== index) })
                                }
                                disabled={disabled}
                              >
                                Remove
                              </button>
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                ) : null}
                <div className="settings-actions">
                  <button
                    type="button"
                    className="settings-button settings-button--ghost"
                    onClick={() =>
                      change({
                        rules: [...values.rules, { assetExtension: '', integrityCheckerType: '' }],
                      })
                    }
                    disabled={disabled}
                  >
                    Add rule
                  </button>
                </div>
              </section>
            </>
          ) : null}
        </div>
      </div>
      {ready ? (
        <SettingsActionsFooter
          dirty={dirty}
          pending={pending}
          saved={save.isSuccess || navigationState?.configurationSaved === true}
          error={save.error?.message ?? (dirty ? validationError : undefined)}
          saveDisabled={disabled || Boolean(validationError)}
          onDiscard={() => {
            setDraft(null);
            save.reset();
          }}
          onSave={() => {
            watchedCreation.current = isNew;
            save.mutate({
              ...values,
              name: values.name.trim(),
              ...(id !== null ? { id } : {}),
            });
          }}
        />
      ) : null}
    </div>
  );
}

function AffectedRepositories({ ids }: { ids: number[] }) {
  const repositories = useRepositories();
  const names = new Map(repositories.data?.map(({ id, name }) => [id, name]));
  return (
    <ul>
      {ids.map((id) => (
        <li key={id}>{names.get(id) ?? `Repository #${id}`}</li>
      ))}
    </ul>
  );
}
