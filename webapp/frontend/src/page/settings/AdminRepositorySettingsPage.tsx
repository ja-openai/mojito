import './settings-page.css';

import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { Link, Navigate } from 'react-router-dom';

import { configurationHistoryQueryKey } from '../../api/configuration-history';
import { fetchRepositoryGenerationExclusions } from '../../api/generation-settings';
import {
  fetchIntegrityCheckerConfigurations,
  fetchRepositoryIntegrityCheckers,
  INTEGRITY_CONFIGURATIONS_QUERY_KEY,
  repositoryIntegrityCheckersQueryKey,
} from '../../api/integrity-checker-configurations';
import {
  fetchRepositoryTargetLocales,
  fetchRepositoryTranslationContext,
  updateRepositorySettings,
} from '../../api/repository-settings';
import { LocaleMultiSelect } from '../../components/LocaleMultiSelect';
import { RepositorySingleSelect } from '../../components/RepositorySingleSelect';
import { SingleSelectDropdown } from '../../components/SingleSelectDropdown';
import { useLocales } from '../../hooks/useLocales';
import { REPOSITORIES_QUERY_KEY, useRepositories } from '../../hooks/useRepositories';
import { useUser } from '../../hooks/useUser';
import { hasSameSet } from '../../utils/arraySelection';
import { useLocaleDisplayNameResolver } from '../../utils/localeDisplayNames';
import { useRepositorySelectionOptions } from '../../utils/repositorySelection';
import type { ConfigurationRestore } from './configuration-history-restore';
import { ConfigurationHistory } from './ConfigurationHistory';
import { IntegrityCheckerRules } from './IntegrityCheckerRules';
import { SettingsActionsFooter } from './SettingsActionsFooter';
import { SettingsSubpageHeader } from './SettingsSubpageHeader';

const EMPTY_LOCALES: string[] = [];
const LOCALE_MODES = [
  { value: 'GLOBAL', label: 'Use global locales' },
  { value: 'OVERRIDE', label: 'Override locale list' },
];
const EXCLUSION_MODES = [
  { value: 'GLOBAL', label: 'Use global exclusions' },
  { value: 'OVERRIDE', label: 'Override exclusions' },
];
const CONTEXT_OPTIONS = [
  { value: 'DEFAULT', label: 'Use server default' },
  { value: 'USAGES', label: 'Shared usage paths within this asset' },
  { value: 'ASSET', label: 'Same asset' },
  { value: 'ID_PREFIX', label: 'Shared ID prefix within this asset' },
  { value: 'NONE', label: 'No related strings' },
];
const CONTEXT_SOURCES = {
  REPOSITORY: 'repository override',
  DEPLOYMENT: 'deployment configuration',
  DEFAULT: 'built-in default',
};
const contextLabel = (mode: string) =>
  CONTEXT_OPTIONS.find((option) => option.value === mode)?.label ?? mode;

export function AdminRepositorySettingsPage() {
  const user = useUser();
  const [repositoryId, setRepositoryId] = useState<number | null>(null);
  if (user.role !== 'ROLE_ADMIN') {
    return <Navigate to="/settings/me" replace />;
  }
  return (
    <RepositorySettingsForm
      key={repositoryId ?? 'none'}
      repositoryId={repositoryId}
      onRepositoryChange={setRepositoryId}
    />
  );
}

function RepositorySettingsForm({
  repositoryId,
  onRepositoryChange,
}: {
  repositoryId: number | null;
  onRepositoryChange: (id: number | null) => void;
}) {
  const queryClient = useQueryClient();
  const repositories = useRepositories();
  const repositoryOptions = useRepositorySelectionOptions(repositories.data);
  const locales = useLocales();
  const resolveLocaleName = useLocaleDisplayNameResolver();
  const queryKey = ['repository-target-locales', repositoryId];
  const settings = useQuery({
    queryKey,
    queryFn: () => fetchRepositoryTargetLocales(repositoryId as number),
    enabled: repositoryId !== null,
    staleTime: 30_000,
  });
  const [draft, setDraft] = useState<{
    inherit: boolean;
    targetLocaleTags: string[];
  } | null>(null);
  const sourceTag = settings.data?.sourceLocaleTag;
  const savedOverride = settings.data?.overrideLocaleTags;
  const inherited = draft?.inherit ?? savedOverride === null;
  const overrideTags =
    draft?.targetLocaleTags ?? savedOverride ?? settings.data?.targetLocaleTags ?? EMPTY_LOCALES;
  const globalTags = (settings.data?.globalLocaleTags ?? EMPTY_LOCALES).filter(
    (tag) => tag !== sourceTag,
  );
  const selectedTags = inherited ? globalTags : overrideTags;
  const dirty =
    settings.data !== undefined &&
    (inherited !== (savedOverride === null) ||
      (!inherited && !hasSameSet(overrideTags, savedOverride ?? EMPTY_LOCALES)));
  const localeOptions = useMemo(
    () =>
      [...new Set([...(locales.data ?? []).map((locale) => locale.bcp47Tag), ...selectedTags])]
        .filter((tag) => tag !== sourceTag)
        .sort((first, second) => first.localeCompare(second))
        .map((tag) => ({ tag, label: resolveLocaleName(tag) })),
    [locales.data, selectedTags, sourceTag, resolveLocaleName],
  );
  const contextQueryKey = ['repository-translation-context', repositoryId];
  const context = useQuery({
    queryKey: contextQueryKey,
    queryFn: () => fetchRepositoryTranslationContext(repositoryId as number),
    enabled: repositoryId !== null,
    staleTime: 30_000,
  });
  const [contextDraft, setContextDraft] = useState<string | null | undefined>(undefined);
  const selectedContext =
    contextDraft === undefined ? (context.data?.overrideMode ?? null) : contextDraft;
  const contextDirty = context.data !== undefined && selectedContext !== context.data.overrideMode;
  const generationQueryKey = ['repository-generation-excluded-locales', repositoryId];
  const generation = useQuery({
    queryKey: generationQueryKey,
    queryFn: () => fetchRepositoryGenerationExclusions(repositoryId as number),
    enabled: repositoryId !== null,
    staleTime: 30_000,
  });
  const [generationDraft, setGenerationDraft] = useState<{
    inherit: boolean;
    localeTags: string[];
  } | null>(null);
  const savedGenerationOverride = generation.data?.overrideLocaleTags;
  const generationInherited = generationDraft?.inherit ?? savedGenerationOverride === null;
  const generationOverrideTags =
    generationDraft?.localeTags ??
    savedGenerationOverride ??
    generation.data?.effectiveLocaleTags ??
    EMPTY_LOCALES;
  const selectedExclusions = generationInherited
    ? (generation.data?.globalLocaleTags ?? EMPTY_LOCALES)
    : generationOverrideTags;
  const generationDirty =
    generation.data !== undefined &&
    (generationInherited !== (savedGenerationOverride === null) ||
      (!generationInherited &&
        !hasSameSet(generationOverrideTags, savedGenerationOverride ?? EMPTY_LOCALES)));
  const generationOptions = useMemo(
    () =>
      [
        ...new Set([
          ...(locales.data ?? []).map((locale) => locale.bcp47Tag),
          ...selectedExclusions,
        ]),
      ]
        .sort((first, second) => first.localeCompare(second))
        .map((tag) => ({ tag, label: resolveLocaleName(tag) })),
    [locales.data, selectedExclusions, resolveLocaleName],
  );
  const integrityQueryKey = repositoryIntegrityCheckersQueryKey(repositoryId);
  const integrity = useQuery({
    queryKey: integrityQueryKey,
    queryFn: () => fetchRepositoryIntegrityCheckers(repositoryId as number),
    enabled: repositoryId !== null,
    staleTime: 30_000,
  });
  const configurations = useQuery({
    queryKey: INTEGRITY_CONFIGURATIONS_QUERY_KEY,
    queryFn: fetchIntegrityCheckerConfigurations,
    enabled: repositoryId !== null,
    staleTime: 30_000,
  });
  const [integrityDraft, setIntegrityDraft] = useState<number | null | undefined>(undefined);
  const selectedConfigurationId =
    integrityDraft === undefined ? (integrity.data?.configurationId ?? null) : integrityDraft;
  const selectedConfiguration = configurations.data?.configurations.find(
    (configuration) => configuration.id === selectedConfigurationId,
  );
  const integrityDirty =
    integrity.data !== undefined && selectedConfigurationId !== integrity.data.configurationId;
  const configurationNames = new Map(
    configurations.data?.configurations.map((configuration) => [
      configuration.id,
      configuration.name,
    ]),
  );
  const integrityOptions = [
    { value: 'LOCAL', label: 'Repository-specific checkers' },
    ...(configurations.data?.configurations ?? []).map((configuration) => ({
      value: String(configuration.id),
      label: configuration.name,
    })),
  ];
  const effectiveRules =
    selectedConfigurationId === null
      ? (integrity.data?.localRules ?? [])
      : (selectedConfiguration?.rules ?? integrity.data?.effectiveRules ?? []);
  const save = useMutation({
    mutationFn: (update: Parameters<typeof updateRepositorySettings>[1]) =>
      updateRepositorySettings(repositoryId as number, update),
    onSuccess: async (saved) => {
      await Promise.all(
        [queryKey, contextQueryKey, generationQueryKey, integrityQueryKey].map((key) =>
          queryClient.cancelQueries({ queryKey: key }),
        ),
      );
      queryClient.setQueryData(queryKey, saved.targetLocales);
      queryClient.setQueryData(contextQueryKey, saved.translationContext);
      queryClient.setQueryData(generationQueryKey, saved.generationExclusions);
      queryClient.setQueryData(integrityQueryKey, saved.integrityCheckers);
      setDraft(null);
      setContextDraft(undefined);
      setGenerationDraft(null);
      setIntegrityDraft(undefined);
      void queryClient.invalidateQueries({ queryKey: INTEGRITY_CONFIGURATIONS_QUERY_KEY });
      void queryClient.invalidateQueries({ queryKey: REPOSITORIES_QUERY_KEY });
      void queryClient.invalidateQueries({
        queryKey: configurationHistoryQueryKey(repositoryId as number),
      });
    },
  });
  const disabled =
    settings.data === undefined ||
    settings.isError ||
    locales.data === undefined ||
    locales.isError ||
    save.isPending;
  const contextDisabled = context.data === undefined || context.isError || save.isPending;
  const generationDisabled =
    generation.data === undefined ||
    generation.isError ||
    locales.data === undefined ||
    locales.isError ||
    save.isPending;
  const effectiveExclusions = generation.data !== undefined ? [...selectedExclusions].sort() : null;
  const integrityDisabled =
    integrity.data === undefined ||
    integrity.isError ||
    configurations.data === undefined ||
    configurations.isError ||
    save.isPending;
  const anySaving = save.isPending;
  const anyDirty = dirty || contextDirty || generationDirty || integrityDirty;

  function discardChanges() {
    setDraft(null);
    setContextDraft(undefined);
    setGenerationDraft(null);
    setIntegrityDraft(undefined);
    save.reset();
  }

  function restoreValues(values: ConfigurationRestore) {
    if (disabled || contextDisabled || generationDisabled || integrityDisabled) return;
    if (values.targetLocaleTags !== undefined) {
      setDraft({
        inherit: values.targetLocaleTags === null,
        targetLocaleTags: values.targetLocaleTags ?? globalTags,
      });
    }
    if (values.contextMode !== undefined) setContextDraft(values.contextMode);
    if (values.integrityCheckers !== undefined)
      setIntegrityDraft(values.integrityCheckers.configurationId);
    if (values.generationExcludedLocaleTags !== undefined) {
      setGenerationDraft({
        inherit: values.generationExcludedLocaleTags === null,
        localeTags: values.generationExcludedLocaleTags ?? generation.data?.globalLocaleTags ?? [],
      });
    }
    save.reset();
  }

  function changeRepository(next: number | null) {
    if (next === repositoryId || anySaving) return;
    if (anyDirty && !window.confirm('Discard unsaved changes for this repository?')) return;
    onRepositoryChange(next);
  }

  return (
    <div className="settings-subpage settings-editor">
      <SettingsSubpageHeader
        backTo="/settings/system"
        backLabel="Back to system settings"
        context="System settings"
        title="Repository settings"
      />
      <div className="settings-editor__scroll">
        <div className="settings-page">
          <div className="settings-field">
            <span className="settings-field__label">Repository</span>
            <RepositorySingleSelect
              options={repositoryOptions}
              value={repositoryId}
              onChange={changeRepository}
              disabled={repositories.isLoading || anySaving}
              placeholder={repositories.isLoading ? 'Loading repositories…' : 'Select repository'}
              buttonAriaLabel="Repository"
              className="settings-repository-select"
            />
            {repositories.isError ? (
              <div className="settings-field">
                <p className="settings-hint is-error" role="alert">
                  {repositories.error.message}
                </p>
                <div className="settings-actions">
                  <button
                    type="button"
                    className="settings-button settings-button--ghost"
                    disabled={repositories.isFetching || anySaving}
                    onClick={() => void repositories.refetch()}
                  >
                    Retry repositories
                  </button>
                </div>
              </div>
            ) : null}
          </div>
          {repositoryId === null ? (
            <p className="settings-hint">Select a repository to configure its settings.</p>
          ) : (
            <>
              <section className="settings-card" aria-labelledby="repository-locales-title">
                <div className="settings-card__header">
                  <h2 id="repository-locales-title">Translation locales</h2>
                </div>
                <p className="settings-page__hint">
                  Use the global list or define a complete list for this repository. An override
                  replaces the global list and does not receive later global changes.
                </p>
                <p className="settings-hint">
                  <Link to="/settings/system/translation-locales">
                    Edit global translation locales
                  </Link>
                </p>
                {sourceTag ? (
                  <p className="settings-hint">
                    Source locale: {resolveLocaleName(sourceTag)} (<code>{sourceTag}</code>)
                  </p>
                ) : null}
                <SingleSelectDropdown
                  label="Locale list"
                  buttonAriaLabel="Translation locale mode"
                  options={LOCALE_MODES}
                  value={inherited ? 'GLOBAL' : 'OVERRIDE'}
                  onChange={(mode) => {
                    setDraft({ inherit: mode === 'GLOBAL', targetLocaleTags: overrideTags });
                    save.reset();
                  }}
                  searchable={false}
                  disabled={disabled}
                />
                <div className="settings-field">
                  <LocaleMultiSelect
                    label="Target locales"
                    options={localeOptions}
                    selectedTags={selectedTags}
                    onChange={(tags) => {
                      setDraft({ inherit: false, targetLocaleTags: tags });
                      save.reset();
                    }}
                    disabled={disabled || inherited}
                    showAllSelectedSummary={false}
                  />
                  <p className="settings-hint">
                    {inherited
                      ? 'Changes to the global list apply automatically. The source locale is excluded.'
                      : 'An empty override removes all target locales. To remove an inherited parent locale, remove its dependent locales too.'}
                  </p>
                  {settings.data ? (
                    <p
                      className="settings-hint"
                      role="group"
                      aria-label="Effective translation locales"
                    >
                      {dirty ? 'Target locales after saving: ' : 'Effective translation locales: '}
                      {selectedTags.length > 0 ? selectedTags.join(', ') : 'None'}
                    </p>
                  ) : null}
                </div>
                {settings.isLoading || locales.isLoading ? (
                  <p className="settings-hint" role="status">
                    Loading translation locales…
                  </p>
                ) : null}
                {settings.isError || locales.isError ? (
                  <div className="settings-field">
                    <p className="settings-hint is-error" role="alert">
                      {settings.error?.message ??
                        locales.error?.message ??
                        'Could not load locales.'}
                    </p>
                    <div className="settings-actions">
                      <button
                        type="button"
                        className="settings-button settings-button--ghost"
                        disabled={settings.isFetching || locales.isFetching || save.isPending}
                        onClick={() => {
                          if (settings.isError) void settings.refetch();
                          if (locales.isError) void locales.refetch();
                        }}
                      >
                        Retry locales
                      </button>
                    </div>
                  </div>
                ) : null}
              </section>
              <section className="settings-card" aria-labelledby="repository-context-title">
                <div className="settings-card__header">
                  <h2 id="repository-context-title">Translation context</h2>
                </div>
                <p className="settings-page__hint">
                  Choose related strings for AI translation. This default applies to manual and
                  automated translation. An explicit request choice takes precedence. Already queued
                  tasks keep their captured settings.
                </p>
                <SingleSelectDropdown
                  label="Related strings"
                  buttonAriaLabel="Translation context"
                  options={CONTEXT_OPTIONS}
                  value={selectedContext ?? 'DEFAULT'}
                  onChange={(mode) => {
                    setContextDraft(mode === 'DEFAULT' ? null : mode);
                    save.reset();
                  }}
                  searchable={false}
                  disabled={contextDisabled}
                />
                {context.data ? (
                  <>
                    <p className="settings-hint">
                      Server default: {contextLabel(context.data.fallbackMode)} (
                      {CONTEXT_SOURCES[context.data.fallbackSource]}). Use server default to remove
                      this repository's override. No related strings is an explicit choice.
                    </p>
                    <p className="settings-hint">
                      Effective context: {contextLabel(context.data.effectiveMode)} (
                      {CONTEXT_SOURCES[context.data.effectiveSource]}).
                    </p>
                    {contextDirty ? (
                      <p className="settings-hint">
                        After saving: {contextLabel(selectedContext ?? context.data.fallbackMode)} (
                        {
                          CONTEXT_SOURCES[
                            selectedContext === null ? context.data.fallbackSource : 'REPOSITORY'
                          ]
                        }
                        ).
                      </p>
                    ) : null}
                  </>
                ) : null}
                {context.isLoading ? (
                  <p className="settings-hint" role="status">
                    Loading translation context…
                  </p>
                ) : null}
                {context.isError ? (
                  <div className="settings-field">
                    <p className="settings-hint is-error" role="alert">
                      {context.error.message}
                    </p>
                    <div className="settings-actions">
                      <button
                        type="button"
                        className="settings-button settings-button--ghost"
                        disabled={context.isFetching || save.isPending}
                        onClick={() => void context.refetch()}
                      >
                        Retry context
                      </button>
                    </div>
                  </div>
                ) : null}
              </section>
              <section className="settings-card" aria-labelledby="repository-generation-title">
                <div className="settings-card__header">
                  <h2 id="repository-generation-title">File generation / pull</h2>
                </div>
                <p className="settings-page__hint">
                  Exclusions prevent localized file generation. Translation and review remain
                  available, and existing generated files are not deleted. Rules also apply to
                  locales added later.
                </p>
                <div
                  className="settings-field"
                  role="group"
                  aria-label="Global generation exclusions"
                >
                  <span className="settings-field__label">Global exclusions</span>
                  <p className="settings-hint">
                    {generation.data !== undefined
                      ? generation.data.globalLocaleTags.join(', ') || 'None'
                      : 'Unavailable'}
                  </p>
                  <p className="settings-hint">
                    Repositories without an override use these exclusions.{' '}
                    <Link to="/settings/system/generation">Manage global exclusions</Link>.
                  </p>
                </div>
                <SingleSelectDropdown
                  label="Exclusion list"
                  buttonAriaLabel="Generation exclusion mode"
                  options={EXCLUSION_MODES}
                  value={generationInherited ? 'GLOBAL' : 'OVERRIDE'}
                  onChange={(mode) => {
                    setGenerationDraft({
                      inherit: mode === 'GLOBAL',
                      localeTags: generationOverrideTags,
                    });
                    save.reset();
                  }}
                  searchable={false}
                  disabled={generationDisabled}
                />
                <div className="settings-field">
                  <span className="settings-field__label">Excluded locales</span>
                  <LocaleMultiSelect
                    label="Excluded locales"
                    buttonAriaLabel="Repository generation exclusions"
                    options={generationOptions}
                    selectedTags={selectedExclusions}
                    onChange={(tags) => {
                      setGenerationDraft({ inherit: false, localeTags: tags });
                      save.reset();
                    }}
                    disabled={generationDisabled || generationInherited}
                    showAllSelectedSummary={false}
                  />
                </div>
                <p className="settings-hint">
                  {generationInherited
                    ? 'Changes to global exclusions apply automatically.'
                    : 'This complete list replaces global exclusions. An empty override removes generation exclusions for this repository.'}
                </p>
                <div
                  className="settings-field"
                  role="group"
                  aria-label="Effective generation exclusions"
                >
                  <span className="settings-field__label">
                    {generationDirty ? 'Effective exclusions after saving' : 'Effective exclusions'}
                  </span>
                  <p className="settings-hint">
                    {effectiveExclusions === null
                      ? 'Unavailable until generation settings load.'
                      : effectiveExclusions.join(', ') || 'None'}
                  </p>
                </div>
                <p className="settings-hint is-warning">
                  Parallel pulls skip excluded locales. Other pulls fail if they request an excluded
                  locale.
                </p>
                {generation.isLoading ? (
                  <p className="settings-hint" role="status">
                    Loading generation exclusions…
                  </p>
                ) : null}
                {generation.isError ? (
                  <div className="settings-field">
                    <p className="settings-hint is-error" role="alert">
                      {generation.error.message}
                    </p>
                    <div className="settings-actions">
                      <button
                        type="button"
                        className="settings-button settings-button--ghost"
                        disabled={generation.isFetching || save.isPending}
                        onClick={() => {
                          if (generation.isError) void generation.refetch();
                        }}
                      >
                        Retry generation exclusions
                      </button>
                    </div>
                  </div>
                ) : null}
              </section>
              <section className="settings-card" aria-labelledby="repository-integrity-title">
                <div className="settings-card__header">
                  <h2 id="repository-integrity-title">Integrity checkers</h2>
                </div>
                <p className="settings-page__hint">
                  Use repository-specific checker rules or select a shared configuration. A shared
                  configuration replaces the repository-specific rules; switching back restores
                  them.
                </p>
                <SingleSelectDropdown
                  label="Integrity checker configuration"
                  buttonAriaLabel="Integrity checker configuration"
                  options={integrityOptions}
                  value={
                    selectedConfigurationId === null ? 'LOCAL' : String(selectedConfigurationId)
                  }
                  onChange={(value) => {
                    setIntegrityDraft(value === null || value === 'LOCAL' ? null : Number(value));
                    save.reset();
                  }}
                  disabled={integrityDisabled}
                />
                <Link className="settings-hint" to="/settings/system/integrity-checkers">
                  Manage integrity checker configurations
                </Link>
                {integrity.isLoading || configurations.isLoading ? (
                  <p className="settings-hint" role="status">
                    Loading integrity checkers…
                  </p>
                ) : null}
                {integrity.isError || configurations.isError ? (
                  <div className="settings-field">
                    <p className="settings-hint is-error" role="alert">
                      {integrity.error?.message ?? configurations.error?.message}
                    </p>
                    <button
                      type="button"
                      className="settings-button settings-button--ghost"
                      disabled={integrity.isFetching || configurations.isFetching || save.isPending}
                      onClick={() => {
                        if (integrity.isError) void integrity.refetch();
                        if (configurations.isError) void configurations.refetch();
                      }}
                    >
                      Retry integrity checkers
                    </button>
                  </div>
                ) : null}
                {integrity.data ? (
                  <div role="group" aria-label="Effective integrity checkers">
                    <p className="settings-hint">
                      {integrityDirty ? 'Checker rules after saving' : 'Effective checker rules'}
                    </p>
                    <IntegrityCheckerRules rules={effectiveRules} />
                    <p className="settings-hint">
                      Shared configuration edits apply to future integrity checks. Existing
                      translations are not rechecked automatically.
                    </p>
                  </div>
                ) : null}
              </section>
              <ConfigurationHistory
                repositoryId={repositoryId}
                configurationNames={configurationNames}
                currentValues={{
                  targetLocaleTags: inherited ? null : overrideTags,
                  contextMode: selectedContext,
                  generationExcludedLocaleTags: generationInherited ? null : generationOverrideTags,
                  integrityCheckers: { configurationId: selectedConfigurationId },
                }}
                onRestore={restoreValues}
                restoreDisabled={
                  disabled || contextDisabled || generationDisabled || integrityDisabled
                }
                hasUnsavedChanges={anyDirty}
              />
            </>
          )}
        </div>
      </div>
      <SettingsActionsFooter
        dirty={anyDirty}
        pending={save.isPending}
        saved={save.isSuccess}
        error={save.error?.message}
        saveDisabled={
          repositoryId === null ||
          disabled ||
          contextDisabled ||
          generationDisabled ||
          integrityDisabled
        }
        idleMessage={
          repositoryId === null ? 'Select a repository to edit its settings' : 'No unsaved changes'
        }
        onDiscard={discardChanges}
        onSave={() =>
          save.mutate({
            targetLocaleTags: inherited ? null : overrideTags,
            contextMode: selectedContext,
            generationExcludedLocaleTags: generationInherited ? null : generationOverrideTags,
            integrityCheckers: { configurationId: selectedConfigurationId },
          })
        }
      />
    </div>
  );
}
