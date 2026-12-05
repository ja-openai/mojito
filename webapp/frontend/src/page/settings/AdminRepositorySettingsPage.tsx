import './settings-page.css';

import { skipToken, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, Navigate } from 'react-router-dom';

import { configurationHistoryQueryKey } from '../../api/configuration-history';
import {
  fetchRepositoryGenerationExclusions,
  updateRepositoryGenerationExclusionOverride,
} from '../../api/generation-settings';
import {
  fetchIntegrityCheckerConfigurations,
  fetchRepositoryIntegrityCheckers,
  INTEGRITY_CONFIGURATIONS_QUERY_KEY,
  updateRepositoryIntegrityCheckers,
} from '../../api/integrity-checker-configurations';
import {
  fetchRepositoryTargetLocales,
  fetchRepositoryTranslationContext,
  type RepositoryTranslationContextMode,
  updateRepositoryTargetLocaleOverride,
  updateRepositoryTranslationContext,
} from '../../api/repository-settings';
import { LocaleMultiSelect } from '../../components/LocaleMultiSelect';
import { RepositorySingleSelect } from '../../components/RepositorySingleSelect';
import {
  SingleSelectDropdown,
  type SingleSelectOption,
} from '../../components/SingleSelectDropdown';
import { useLocales } from '../../hooks/useLocales';
import { REPOSITORIES_QUERY_KEY, useRepositories } from '../../hooks/useRepositories';
import { useUser } from '../../hooks/useUser';
import { hasSameSet } from '../../utils/arraySelection';
import { useLocaleDisplayNameResolver } from '../../utils/localeDisplayNames';
import { useRepositorySelectionOptions } from '../../utils/repositorySelection';
import { GlobalRepositoryLocaleEditor } from './AdminGlobalLocaleSettingsPage';
import { ConfigurationHistory } from './ConfigurationHistory';
import { IntegrityCheckerRules } from './IntegrityCheckerRules';
import { SettingsActionsFooter } from './SettingsActionsFooter';
import { SettingsSubpageHeader } from './SettingsSubpageHeader';
import { TRANSLATION_CONTEXT_OPTIONS } from './translation-context-options';

const CONTEXT_OPTIONS: SingleSelectOption<RepositoryTranslationContextMode | 'DEFAULT'>[] = [
  {
    value: 'DEFAULT',
    label: 'No override (use global setting)',
    helper: 'Follow the global context setting, including future changes to it.',
  },
  ...TRANSLATION_CONTEXT_OPTIONS,
];

type LocaleList = { inherit: boolean; tags: string[] };

function localeList(override: string[] | null, effective: string[]): LocaleList {
  return { inherit: override === null, tags: override ?? effective };
}

function sameLocaleList(a: LocaleList, b: LocaleList) {
  return a.inherit === b.inherit && (a.inherit || hasSameSet(a.tags, b.tags));
}

function contextLabel(mode: RepositoryTranslationContextMode) {
  return CONTEXT_OPTIONS.find((option) => option.value === mode)?.label ?? mode;
}

function useRepositorySetting<Saved, Value>(
  repositoryId: number | null,
  key: string,
  load: (id: number) => Promise<Saved>,
  update: (id: number, value: Value) => Promise<Saved>,
  getValue: (saved: Saved) => Value,
  sameValue: (first: Value, second: Value) => boolean,
  onSaved?: () => void,
) {
  const client = useQueryClient();
  const keyForRepository = [key, repositoryId];
  const query = useQuery({
    queryKey: keyForRepository,
    queryFn: repositoryId === null ? skipToken : () => load(repositoryId),
    staleTime: 30_000,
  });
  const [draft, setDraft] = useState<Value>();
  const saved = query.data === undefined ? undefined : getValue(query.data);
  const dirty = draft !== undefined && saved !== undefined && !sameValue(draft, saved);
  const mutation = useMutation({
    mutationFn: ({ id, value }: { id: number; value: Value }) => update(id, value),
    onSuccess: async (result, { id }) => {
      await client.cancelQueries({ queryKey: keyForRepository });
      client.setQueryData(keyForRepository, result);
      void client.invalidateQueries({ queryKey: configurationHistoryQueryKey(id) });
      setDraft(undefined);
      onSaved?.();
    },
  });
  return {
    query,
    value: draft === undefined ? saved : draft,
    dirty,
    pending: mutation.isPending,
    saved: mutation.isSuccess,
    error: mutation.error,
    edit: (value: Value) => {
      setDraft(value);
      mutation.reset();
    },
    reset() {
      setDraft(undefined);
      mutation.reset();
    },
    save() {
      if (repositoryId !== null && dirty) {
        mutation.mutate({ id: repositoryId, value: draft });
      } else {
        mutation.reset();
      }
    },
  };
}

type QueryStatus = {
  isLoading: boolean;
  isFetching: boolean;
  error: Error | null;
  refetch: () => Promise<unknown>;
};

function LoadStatus({ label, queries }: { label: string; queries: QueryStatus[] }) {
  const failed = queries.filter((query) => query.error);
  if (failed.length) {
    return (
      <div className="settings-field">
        <p className="settings-hint is-error" role="alert">
          {failed.map((query) => query.error?.message).join(' ')}
        </p>
        <button
          type="button"
          className="settings-button settings-button--ghost"
          disabled={failed.some((query) => query.isFetching)}
          onClick={() => failed.forEach((query) => void query.refetch())}
        >
          Retry {label}
        </button>
      </div>
    );
  }
  return queries.some((query) => query.isLoading) ? (
    <p className="settings-hint" role="status">
      Loading {label}…
    </p>
  ) : null;
}

export function AdminRepositorySettingsPage() {
  const user = useUser();
  if (user.role !== 'ROLE_ADMIN') return <Navigate to="/settings/me" replace />;
  return <RepositorySettingsForm />;
}

function RepositorySettingsForm() {
  const [repositoryId, setRepositoryId] = useState<number | null>(null);
  const queryClient = useQueryClient();
  const repositories = useRepositories();
  const repositoryOptions = useRepositorySelectionOptions(repositories.data);
  const locales = useLocales();
  const resolveLocaleName = useLocaleDisplayNameResolver();
  const targets = useRepositorySetting(
    repositoryId,
    'repository-target-locales',
    fetchRepositoryTargetLocales,
    (id, list: LocaleList) =>
      updateRepositoryTargetLocaleOverride(id, list.inherit ? null : list.tags),
    (data) => localeList(data.overrideLocaleTags, data.targetLocaleTags),
    sameLocaleList,
    () => void queryClient.invalidateQueries({ queryKey: REPOSITORIES_QUERY_KEY }),
  );
  const context = useRepositorySetting(
    repositoryId,
    'repository-translation-context',
    fetchRepositoryTranslationContext,
    updateRepositoryTranslationContext,
    (data) => data.overrideMode,
    Object.is,
  );
  const exclusions = useRepositorySetting(
    repositoryId,
    'repository-generation-excluded-locales',
    fetchRepositoryGenerationExclusions,
    (id, list: LocaleList) =>
      updateRepositoryGenerationExclusionOverride(id, list.inherit ? null : list.tags),
    (data) => localeList(data.overrideLocaleTags, data.effectiveLocaleTags),
    sameLocaleList,
  );
  const checkerCatalog = useQuery({
    queryKey: INTEGRITY_CONFIGURATIONS_QUERY_KEY,
    queryFn: fetchIntegrityCheckerConfigurations,
    enabled: repositoryId !== null,
  });
  const integrity = useRepositorySetting(
    repositoryId,
    'repository-integrity-checkers',
    fetchRepositoryIntegrityCheckers,
    updateRepositoryIntegrityCheckers,
    (settings) => settings.configurationId,
    Object.is,
    () => {
      void queryClient.invalidateQueries({ queryKey: INTEGRITY_CONFIGURATIONS_QUERY_KEY });
      void queryClient.invalidateQueries({ queryKey: REPOSITORIES_QUERY_KEY });
    },
  );
  const checkerOptions = (checkerCatalog.data?.configurations ?? []).map(({ id, name }) => ({
    value: id,
    label: name,
  }));
  const selectedRules =
    integrity.value === null
      ? integrity.query.data?.localRules
      : checkerCatalog.data?.configurations.find((config) => config.id === integrity.value)?.rules;
  const repository = repositories.data?.find((item) => item.id === repositoryId);
  const sourceTag = targets.query.data?.sourceLocaleTag ?? repository?.sourceLocale?.bcp47Tag;
  function localeOptions(selected: string[], exclude?: string) {
    const tags = [...(locales.data ?? []).map((locale) => locale.bcp47Tag), ...selected];
    return [...new Set(tags)]
      .filter((tag) => tag !== exclude)
      .sort((first, second) => first.localeCompare(second))
      .map((tag) => ({ tag, label: resolveLocaleName(tag) }));
  }

  const targetsDisabled = targets.value === undefined || !locales.data || targets.pending;
  const contextDisabled = !context.query.data || context.pending;
  const exclusionsDisabled = !exclusions.value || !locales.data || exclusions.pending;
  const targetTags = targets.value?.inherit
    ? (targets.query.data?.globalLocaleTags ?? []).filter((tag) => tag !== sourceTag)
    : (targets.value?.tags ?? []);
  const globalExclusions = exclusions.query.data?.globalLocaleTags;
  const excludedTags = exclusions.value?.inherit
    ? (globalExclusions ?? [])
    : (exclusions.value?.tags ?? []);
  const sections = [
    { label: 'Translation locales', setting: targets },
    { label: 'Translation context', setting: context },
    { label: 'Generation exclusions', setting: exclusions },
    { label: 'Integrity checkers', setting: integrity },
  ];
  const dirty = sections.some(({ setting }) => setting.dirty);
  const anySaving = sections.some(({ setting }) => setting.pending);
  const saved = sections.filter(({ setting }) => setting.saved);
  const errors = sections.flatMap(({ label, setting }) =>
    setting.error ? [`Could not save ${label.toLowerCase()}. ${setting.error.message}`] : [],
  );
  if (errors.length) errors.push(...saved.map(({ label }) => `${label} saved.`));

  function changeRepository(next: number | null) {
    if (next === repositoryId || anySaving) return;
    if (dirty && !window.confirm('Discard unsaved changes for this repository?')) return;
    sections.forEach(({ setting }) => setting.reset());
    setRepositoryId(next);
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
          <details open className="repository-globals">
            <summary className="repository-globals__heading">Global repository settings</summary>
            <div className="repository-globals__list">
              <GlobalRepositoryLocaleEditor setting="translation" />
              <GlobalRepositoryLocaleEditor setting="generation" />
              <Link className="repository-globals__row" to="/settings/system/integrity-checkers">
                Manage checker configurations <span aria-hidden="true">→</span>
              </Link>
              <Link className="repository-globals__row" to="/settings/system/ai-translate">
                Edit global AI translation settings <span aria-hidden="true">→</span>
              </Link>
            </div>
          </details>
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
            <LoadStatus label="repositories" queries={[repositories]} />
          </div>
          {repositoryId === null ? (
            <p className="settings-hint">Select a repository to configure its settings.</p>
          ) : (
            <>
              <section className="settings-card" aria-labelledby="repository-locales-title">
                <div className="settings-card__header">
                  <h2 id="repository-locales-title">Translation locales</h2>
                </div>
                {sourceTag && (
                  <p className="settings-hint">
                    Source locale: {resolveLocaleName(sourceTag)} (<code>{sourceTag}</code>)
                  </p>
                )}
                {repository?.isGlossary ? (
                  <p className="settings-hint">
                    Glossary repositories use their own translation locales.
                  </p>
                ) : (
                  <SingleSelectDropdown
                    label="Translation locale list"
                    buttonAriaLabel="Translation locale mode"
                    options={[
                      { value: 'GLOBAL', label: 'Use global locales' },
                      { value: 'OVERRIDE', label: 'Override locale list' },
                    ]}
                    value={targets.value?.inherit ? 'GLOBAL' : 'OVERRIDE'}
                    onChange={(mode) =>
                      targets.edit({
                        inherit: mode === 'GLOBAL',
                        tags: targets.value?.tags ?? [],
                      })
                    }
                    searchable={false}
                    disabled={targetsDisabled}
                  />
                )}
                <LocaleMultiSelect
                  label="Target locales"
                  options={localeOptions(targetTags, sourceTag)}
                  selectedTags={targetTags}
                  onChange={(tags) => targets.edit({ inherit: false, tags })}
                  disabled={targetsDisabled || targets.value?.inherit}
                  showAllSelectedSummary={false}
                />
                <p className="settings-hint">
                  New locales inherit from the source locale. To remove a parent locale, remove its
                  dependent locales first.
                </p>
                {targets.query.data && (
                  <p
                    className="settings-hint"
                    role="group"
                    aria-label="Effective translation locales"
                  >
                    {targets.dirty
                      ? 'Target locales after saving: '
                      : 'Effective translation locales: '}
                    {targetTags.join(', ') || 'None'}
                  </p>
                )}
                <LoadStatus label="locales" queries={[targets.query, locales]} />
              </section>

              <section className="settings-card" aria-labelledby="repository-context-title">
                <div className="settings-card__header">
                  <h2 id="repository-context-title">Translation context</h2>
                </div>
                <p className="settings-hint">
                  Choose which other strings Mojito sends to the AI when translating a string in
                  this repository. An individual translation request can override this choice.
                </p>
                <SingleSelectDropdown
                  label="Related strings"
                  buttonAriaLabel="Translation context"
                  options={CONTEXT_OPTIONS}
                  value={context.value ?? 'DEFAULT'}
                  onChange={(mode) => context.edit(mode === 'DEFAULT' ? null : mode)}
                  searchable={false}
                  disabled={contextDisabled}
                />
                {context.query.data && (
                  <>
                    <p className="settings-hint">
                      Global setting: {contextLabel(context.query.data.defaultMode)}.
                    </p>
                    <p className="settings-hint">
                      Effective context:{' '}
                      {contextLabel(
                        context.query.data.overrideMode ?? context.query.data.defaultMode,
                      )}{' '}
                      (
                      {context.query.data.overrideMode === null
                        ? 'global setting'
                        : 'repository override'}
                      ).
                    </p>
                    {context.dirty && (
                      <p className="settings-hint">
                        After saving:{' '}
                        {contextLabel(context.value ?? context.query.data.defaultMode)} (
                        {context.value === null ? 'global setting' : 'repository override'}).
                      </p>
                    )}
                  </>
                )}
                <LoadStatus label="context" queries={[context.query]} />
              </section>

              <section className="settings-card" aria-labelledby="repository-generation-title">
                <div className="settings-card__header">
                  <h2 id="repository-generation-title">File generation / pull</h2>
                </div>
                <p className="settings-hint">
                  Excluded locales remain available for translation and review. Existing generated
                  files are kept.
                </p>
                <div
                  className="settings-field"
                  role="group"
                  aria-label="Global generation exclusions"
                >
                  <span className="settings-field__label">Global exclusions</span>
                  <p className="settings-hint">
                    {globalExclusions ? globalExclusions.join(', ') || 'None' : 'Unavailable'}
                  </p>
                </div>
                <div className="settings-field">
                  <SingleSelectDropdown
                    label="Generation exclusion list"
                    buttonAriaLabel="Generation exclusion mode"
                    options={[
                      { value: 'GLOBAL', label: 'Use global exclusions' },
                      { value: 'OVERRIDE', label: 'Override exclusions' },
                    ]}
                    value={exclusions.value?.inherit ? 'GLOBAL' : 'OVERRIDE'}
                    onChange={(mode) =>
                      exclusions.edit({
                        inherit: mode === 'GLOBAL',
                        tags: exclusions.value?.tags ?? [],
                      })
                    }
                    searchable={false}
                    disabled={exclusionsDisabled}
                  />
                  <LocaleMultiSelect
                    label="Excluded locales"
                    buttonAriaLabel="Repository generation exclusions"
                    options={localeOptions(excludedTags)}
                    selectedTags={excludedTags}
                    onChange={(tags) => exclusions.edit({ inherit: false, tags })}
                    disabled={exclusionsDisabled || exclusions.value?.inherit}
                    showAllSelectedSummary={false}
                  />
                </div>
                <div
                  className="settings-field"
                  role="group"
                  aria-label="Effective generation exclusions"
                >
                  <span className="settings-field__label">
                    {exclusions.dirty
                      ? 'Effective exclusions after saving'
                      : 'Effective exclusions'}
                  </span>
                  <p className="settings-hint">
                    {exclusions.query.data
                      ? [...excludedTags].sort().join(', ') || 'None'
                      : 'Unavailable until generation settings load.'}
                  </p>
                </div>
                <LoadStatus label="generation exclusions" queries={[exclusions.query]} />
              </section>
              <section className="settings-card" aria-labelledby="repository-integrity-title">
                <h2 id="repository-integrity-title">Integrity checkers</h2>
                <p className="settings-hint">
                  Choose a shared configuration to follow its rule changes. Choose
                  repository-specific rules to use this repository’s own checks again.
                </p>
                <SingleSelectDropdown
                  label="Checker configuration"
                  options={checkerOptions}
                  value={integrity.value ?? null}
                  noneLabel="Repository-specific rules"
                  placeholder={
                    integrity.value === undefined
                      ? 'Select configuration'
                      : 'Repository-specific rules'
                  }
                  onChange={integrity.edit}
                  disabled={
                    !checkerCatalog.data || integrity.value === undefined || integrity.pending
                  }
                />
                {selectedRules && <IntegrityCheckerRules rules={selectedRules} />}
                <LoadStatus
                  label="integrity checkers"
                  queries={[integrity.query, checkerCatalog]}
                />
              </section>
              <ConfigurationHistory
                configurationNames={
                  new Map(checkerOptions.map((option) => [option.value, option.label]))
                }
                scope={repositoryId}
                currentValues={{
                  targetLocaleTags: targets.value?.inherit ? null : targets.value?.tags,
                  contextMode: context.value,
                  integrityConfigurationId: integrity.value,
                  generationExcludedLocaleTags: exclusions.value?.inherit
                    ? null
                    : exclusions.value?.tags,
                }}
                restoreDisabled={anySaving}
                onRestore={({
                  targetLocaleTags,
                  contextMode,
                  generationExcludedLocaleTags,
                  integrityConfigurationId,
                }) => {
                  if (integrityConfigurationId !== undefined)
                    integrity.edit(integrityConfigurationId);
                  if (targetLocaleTags !== undefined)
                    targets.edit(
                      localeList(targetLocaleTags, targets.query.data?.globalLocaleTags ?? []),
                    );
                  if (contextMode !== undefined) context.edit(contextMode);
                  if (generationExcludedLocaleTags !== undefined)
                    exclusions.edit(
                      localeList(generationExcludedLocaleTags, globalExclusions ?? []),
                    );
                }}
              />
            </>
          )}
        </div>
      </div>
      {repositoryId !== null && (
        <SettingsActionsFooter
          dirty={dirty}
          pending={anySaving}
          saved={saved.length > 0}
          idleMessage="No unsaved repository changes"
          error={errors.join(' ')}
          onSave={() => sections.forEach(({ setting }) => setting.save())}
          onDiscard={() => sections.forEach(({ setting }) => setting.reset())}
        />
      )}
    </div>
  );
}
