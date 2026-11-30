import './settings-page.css';

import { useMutation, useMutationState, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef } from 'react';
import { Link, Navigate, useLocation, useNavigate, useParams } from 'react-router-dom';

import {
  fetchIntegrityCheckerConfigurations,
  INTEGRITY_CONFIGURATIONS_QUERY_KEY,
  type IntegrityCheckerConfiguration,
  type IntegrityCheckerConfigurationsResponse,
  type IntegrityCheckerConfigurationUpdate,
  saveIntegrityCheckerConfiguration,
} from '../../api/integrity-checker-configurations';
import { SingleSelectDropdown } from '../../components/SingleSelectDropdown';
import { useRepositories } from '../../hooks/useRepositories';
import { useUser } from '../../hooks/useUser';
import { IntegrityConfigurationHistory } from './ConfigurationHistory';
import { SettingsActionsFooter } from './SettingsActionsFooter';
import { SettingsSubpageHeader } from './SettingsSubpageHeader';
import { useIntegrityConfigurationDraft } from './useIntegrityConfigurationDraft';

const CONFIGURATIONS_PATH = '/settings/system/integrity-checkers';

const EMPTY: IntegrityCheckerConfigurationUpdate = { name: '', rules: [] };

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
        backTo="/settings/system"
        backLabel="Back to system settings"
        context="System settings"
        title="Integrity checker configurations"
      />
      <div className="settings-editor__scroll">
        <div className="settings-page">
          <div className="settings-integrity-toolbar">
            <p className="settings-page__hint">
              Create reusable checker rules and assign them to repositories.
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
              <p className="settings-hint">
                No configurations yet. Create a configuration to start defining shared checker
                rules.
              </p>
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
  const repositories = useRepositories();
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
      void queryClient.invalidateQueries({ queryKey: ['configuration-history'] });
    },
  });
  const disabled = !settings.data || settings.isError || pending;
  const invalid = !values.name.trim() || values.rules.some((rule) => !rule.integrityCheckerType);
  const back = () => {
    if (pending) return;
    if (dirty && !window.confirm('Discard unsaved changes to this configuration?')) return;
    setDraft(null);
    void navigate(CONFIGURATIONS_PATH);
  };
  const change = (patch: Partial<IntegrityCheckerConfigurationUpdate>) => {
    const next = { name: values.name, rules: values.rules, ...patch };
    setDraft(sameConfiguration(next, saved ?? EMPTY) ? null : next);
    save.reset();
  };
  const ready = settings.data && !settings.isError && (isNew || saved);
  const repositoryCount = saved?.repositoryIds.length ?? 0;
  const repositoryNames = new Map(
    repositories.data?.map((repository) => [repository.id, repository.name]),
  );

  return (
    <div className="settings-subpage settings-editor settings-integrity-page">
      <SettingsSubpageHeader
        backTo={CONFIGURATIONS_PATH}
        backLabel="Back to configurations"
        onBack={back}
        context="Integrity checker configurations"
        title={isNew ? 'New configuration' : (saved?.name ?? 'Configuration')}
        rightContent={
          saved ? (
            <IntegrityConfigurationHistory
              key={saved.id}
              configurationId={saved.id}
              currentValues={values}
              onRestore={(patch) => change(patch)}
              restoreDisabled={disabled}
              hasUnsavedChanges={dirty}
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
                <p className="settings-page__hint">
                  Used by {repositoryCount} {repositoryCount === 1 ? 'repository' : 'repositories'}.
                </p>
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
                  Rules match the last file extension exactly, without a leading dot. Matching is
                  case-sensitive; wildcards and compound suffixes are not supported. Leave the
                  extension empty for extensionless assets.
                </p>
                {values.rules.length === 0 ? (
                  <p className="settings-hint">
                    No configured checkers. Add a rule to select an integrity checker.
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
                                placeholder="json"
                                disabled={disabled}
                                onChange={(event) =>
                                  change({
                                    rules: values.rules.map((item, i) =>
                                      i === index
                                        ? { ...item, assetExtension: event.target.value }
                                        : item,
                                    ),
                                  })
                                }
                              />
                            </td>
                            <td>
                              <SingleSelectDropdown
                                label="Checker"
                                buttonAriaLabel={`Checker ${index + 1}`}
                                value={rule.integrityCheckerType || null}
                                options={(settings.data?.checkerTypes ?? []).map((type) => ({
                                  value: type,
                                  label: type,
                                }))}
                                onChange={(type) =>
                                  change({
                                    rules: values.rules.map((item, i) =>
                                      i === index
                                        ? { ...item, integrityCheckerType: type ?? '' }
                                        : item,
                                    ),
                                  })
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
              {!isNew ? (
                <section className="settings-card" aria-labelledby="integrity-impact-title">
                  <div className="settings-card__header">
                    <h2 id="integrity-impact-title">Repositories using this configuration</h2>
                  </div>
                  <p className="settings-hint">
                    {repositoryCount > 0
                      ? 'Saving changes updates these repositories’ checker rules for future integrity checks. Existing translations are not rechecked automatically.'
                      : 'No repositories use this configuration yet.'}
                  </p>
                  {saved && saved.repositoryIds.length > 0 ? (
                    <ul>
                      {saved.repositoryIds.map((id) => (
                        <li key={id}>{repositoryNames.get(id) ?? `Repository #${id}`}</li>
                      ))}
                    </ul>
                  ) : null}
                </section>
              ) : null}
            </>
          ) : null}
        </div>
      </div>
      {ready ? (
        <SettingsActionsFooter
          dirty={dirty}
          pending={pending}
          saved={save.isSuccess || navigationState?.configurationSaved === true}
          error={save.error?.message}
          saveDisabled={disabled || invalid}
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
