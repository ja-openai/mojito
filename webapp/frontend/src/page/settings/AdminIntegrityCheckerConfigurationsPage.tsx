import './settings-page.css';

import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Navigate } from 'react-router-dom';

import {
  fetchIntegrityCheckerConfigurations,
  INTEGRITY_CONFIGURATIONS_QUERY_KEY,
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

export function AdminIntegrityCheckerConfigurationsPage() {
  const user = useUser();
  if (user.role !== 'ROLE_ADMIN') return <Navigate to="/settings/me" replace />;
  return <IntegrityConfigurationsForm />;
}

function IntegrityConfigurationsForm() {
  const queryClient = useQueryClient();
  const settings = useQuery({
    queryKey: INTEGRITY_CONFIGURATIONS_QUERY_KEY,
    queryFn: fetchIntegrityCheckerConfigurations,
    staleTime: 30_000,
  });
  const repositories = useRepositories();
  const [selection, setSelection] = useState<number | 'NEW' | null>(null);
  const [draft, setDraft] = useState<IntegrityCheckerConfigurationUpdate | null>(null);
  const saved = settings.data?.configurations.find(
    (configuration) => configuration.id === selection,
  );
  const values = draft ?? saved ?? EMPTY;
  const dirty = selection !== null && !sameConfiguration(values, saved ?? EMPTY);
  const save = useMutation({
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
      setSelection(configuration.id);
      setDraft(null);
      void queryClient.invalidateQueries({ queryKey: ['repository-integrity-checkers'] });
      void queryClient.invalidateQueries({ queryKey: ['configuration-history'] });
    },
  });
  const disabled = !settings.data || settings.isError || save.isPending;
  const invalid = !values.name.trim() || values.rules.some((rule) => !rule.integrityCheckerType);
  const select = (next: number | 'NEW' | null) => {
    if (next === selection || save.isPending) return;
    if (dirty && !window.confirm('Discard unsaved changes to this configuration?')) return;
    setSelection(next);
    setDraft(null);
    save.reset();
  };
  const change = (patch: Partial<IntegrityCheckerConfigurationUpdate>) => {
    setDraft({ name: values.name, rules: values.rules, ...patch });
    save.reset();
  };
  const repositoryNames = new Map(
    repositories.data?.map((repository) => [repository.id, repository.name]),
  );

  return (
    <div className="settings-subpage settings-editor">
      <SettingsSubpageHeader
        backTo="/settings/system"
        backLabel="Back to system settings"
        context="System settings"
        title="Integrity checker configurations"
      />
      <div className="settings-editor__scroll">
        <div className="settings-page">
          <p className="settings-page__hint">
            Create named configurations and reuse them across repositories. A selected configuration
            replaces the repository-specific checker rules.
          </p>
          <div className="settings-field">
            <span className="settings-field__label">Configuration</span>
            <SingleSelectDropdown<number | 'NEW'>
              label="Configuration"
              buttonAriaLabel="Integrity checker configuration"
              options={(settings.data?.configurations ?? []).map((configuration) => ({
                value: configuration.id,
                label: configuration.name,
              }))}
              value={selection === 'NEW' ? null : selection}
              onChange={select}
              placeholder={selection === 'NEW' ? 'New configuration' : 'Select configuration'}
              disabled={disabled}
            />
            <div className="settings-actions">
              <button
                type="button"
                className="settings-button settings-button--ghost"
                onClick={() => select('NEW')}
                disabled={disabled || selection === 'NEW'}
              >
                New configuration
              </button>
            </div>
          </div>
          {settings.isLoading ? (
            <p className="settings-hint" role="status">
              Loading configurations…
            </p>
          ) : null}
          {settings.isError ? (
            <div className="settings-field">
              <p role="alert" className="settings-hint is-error">
                {settings.error.message}
              </p>
              <button
                type="button"
                className="settings-button settings-button--ghost"
                onClick={() => void settings.refetch()}
                disabled={settings.isFetching}
              >
                Retry configurations
              </button>
            </div>
          ) : null}
          {selection !== null ? (
            <>
              <section className="settings-card" aria-labelledby="integrity-configuration-title">
                <div className="settings-card__header">
                  <h2 id="integrity-configuration-title">
                    {selection === 'NEW' ? 'New configuration' : (saved?.name ?? 'Configuration')}
                  </h2>
                </div>
                <label className="settings-field">
                  <span className="settings-field__label">Name</span>
                  <input
                    className="settings-input"
                    value={values.name}
                    maxLength={120}
                    placeholder="python-monorepo"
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
                <div className="settings-integrity-rule-list">
                  {values.rules.map((rule, index) => (
                    <div className="settings-integrity-rule" key={index}>
                      <label className="settings-field">
                        <span className="settings-field__label">Asset extension</span>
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
                      </label>
                      <div className="settings-field">
                        <span className="settings-field__label">Checker</span>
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
                                i === index ? { ...item, integrityCheckerType: type ?? '' } : item,
                              ),
                            })
                          }
                          disabled={disabled}
                        />
                      </div>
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
                    </div>
                  ))}
                </div>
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
              <section className="settings-card" aria-labelledby="integrity-impact-title">
                <div className="settings-card__header">
                  <h2 id="integrity-impact-title">Repositories using this configuration</h2>
                </div>
                <p className="settings-hint">
                  {saved?.repositoryIds.length ?? 0}{' '}
                  {saved?.repositoryIds.length === 1 ? 'repository' : 'repositories'}. Saving
                  changes updates their checker rules for future integrity checks. Existing
                  translations are not rechecked automatically.
                </p>
                {saved && saved.repositoryIds.length > 0 ? (
                  <ul>
                    {saved.repositoryIds.map((id) => (
                      <li key={id}>{repositoryNames.get(id) ?? `Repository #${id}`}</li>
                    ))}
                  </ul>
                ) : null}
              </section>
              {saved ? (
                <IntegrityConfigurationHistory
                  key={saved.id}
                  configurationId={saved.id}
                  currentValues={values}
                  onRestore={(patch) => change(patch)}
                  restoreDisabled={disabled}
                  hasUnsavedChanges={dirty}
                />
              ) : null}
            </>
          ) : (
            <p className="settings-hint">
              Select a configuration or create one to edit its checker rules.
            </p>
          )}
        </div>
      </div>
      <SettingsActionsFooter
        dirty={dirty}
        pending={save.isPending}
        saved={save.isSuccess}
        error={save.error?.message}
        saveDisabled={disabled || invalid}
        idleMessage={
          selection === null ? 'Select a configuration to edit its settings' : 'No unsaved changes'
        }
        onDiscard={() => {
          setDraft(null);
          save.reset();
        }}
        onSave={() =>
          save.mutate({
            ...values,
            name: values.name.trim(),
            ...(typeof selection === 'number' ? { id: selection } : {}),
          })
        }
      />
    </div>
  );
}
