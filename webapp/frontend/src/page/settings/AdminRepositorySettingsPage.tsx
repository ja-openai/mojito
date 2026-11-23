import './settings-page.css';

import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { Link, Navigate } from 'react-router-dom';

import {
  fetchGenerationExcludedLocales,
  fetchRepositoryGenerationExcludedLocales,
  updateRepositoryGenerationExcludedLocales,
} from '../../api/generation-settings';
import {
  fetchRepositoryTargetLocales,
  fetchRepositoryTranslationContext,
  updateRepositoryTargetLocales,
  updateRepositoryTranslationContext,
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
import { SettingsSubpageHeader } from './SettingsSubpageHeader';

const EMPTY_LOCALES: string[] = [];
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
  const [draft, setDraft] = useState<string[] | null>(null);
  const selectedTags = draft ?? settings.data?.targetLocaleTags ?? EMPTY_LOCALES;
  const dirty =
    settings.data !== undefined && !hasSameSet(selectedTags, settings.data.targetLocaleTags);
  const sourceTag = settings.data?.sourceLocaleTag;
  const generationSourceTag =
    sourceTag ??
    repositories.data?.find((item) => item.id === repositoryId)?.sourceLocale?.bcp47Tag;
  const localeOptions = useMemo(
    () =>
      [...new Set([...(locales.data ?? []).map((locale) => locale.bcp47Tag), ...selectedTags])]
        .filter((tag) => tag !== sourceTag)
        .sort((first, second) => first.localeCompare(second))
        .map((tag) => ({ tag, label: resolveLocaleName(tag) })),
    [locales.data, selectedTags, sourceTag, resolveLocaleName],
  );
  const save = useMutation({
    mutationFn: (tags: string[]) => updateRepositoryTargetLocales(repositoryId as number, tags),
    onSuccess: async (saved) => {
      await queryClient.cancelQueries({ queryKey });
      queryClient.setQueryData(queryKey, saved);
      setDraft(null);
      void queryClient.invalidateQueries({ queryKey: REPOSITORIES_QUERY_KEY });
    },
  });
  const disabled = settings.data === undefined || locales.data === undefined || save.isPending;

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
  const saveContext = useMutation({
    mutationFn: (mode: string | null) =>
      updateRepositoryTranslationContext(repositoryId as number, mode),
    onSuccess: async (saved) => {
      await queryClient.cancelQueries({ queryKey: contextQueryKey });
      queryClient.setQueryData(contextQueryKey, saved);
      setContextDraft(undefined);
    },
  });
  const contextDisabled = context.data === undefined || saveContext.isPending;

  const generationQueryKey = ['repository-generation-excluded-locales', repositoryId];
  const generation = useQuery({
    queryKey: generationQueryKey,
    queryFn: () => fetchRepositoryGenerationExcludedLocales(repositoryId as number),
    enabled: repositoryId !== null,
    staleTime: 30_000,
  });
  const globalGeneration = useQuery({
    queryKey: ['generation-excluded-locales'],
    queryFn: fetchGenerationExcludedLocales,
    enabled: repositoryId !== null,
    staleTime: 30_000,
  });
  const [generationDraft, setGenerationDraft] = useState<string[] | null>(null);
  const selectedExclusions = generationDraft ?? generation.data ?? EMPTY_LOCALES;
  const generationDirty =
    generation.data !== undefined && !hasSameSet(selectedExclusions, generation.data);
  const generationOptions = useMemo(
    () =>
      [
        ...new Set([
          ...(locales.data ?? []).map((locale) => locale.bcp47Tag),
          ...selectedExclusions,
        ]),
      ]
        .filter((tag) => tag !== generationSourceTag)
        .sort((first, second) => first.localeCompare(second))
        .map((tag) => ({ tag, label: resolveLocaleName(tag) })),
    [locales.data, selectedExclusions, generationSourceTag, resolveLocaleName],
  );
  const saveGeneration = useMutation({
    mutationFn: (tags: string[]) =>
      updateRepositoryGenerationExcludedLocales(repositoryId as number, tags),
    onSuccess: async (saved) => {
      await queryClient.cancelQueries({ queryKey: generationQueryKey });
      queryClient.setQueryData(generationQueryKey, saved);
      setGenerationDraft(null);
    },
  });
  const generationDisabled =
    generation.data === undefined ||
    locales.data === undefined ||
    !generationSourceTag ||
    saveGeneration.isPending;
  const effectiveExclusions =
    globalGeneration.data !== undefined && generation.data !== undefined
      ? [...new Set([...globalGeneration.data, ...selectedExclusions])].sort()
      : null;
  const anySaving = save.isPending || saveContext.isPending || saveGeneration.isPending;
  const anyDirty = dirty || contextDirty || generationDirty;

  function changeRepository(next: number | null) {
    if (next === repositoryId || anySaving) return;
    if (anyDirty && !window.confirm('Discard unsaved changes for this repository?')) return;
    onRepositoryChange(next);
  }

  return (
    <div className="settings-subpage">
      <SettingsSubpageHeader
        backTo="/settings/system"
        backLabel="Back to system settings"
        context="System settings"
        title="Repository settings"
      />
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
                Choose the target locales available for translation. Existing inheritance and
                translation requirements are preserved. New locales inherit from the source locale.
              </p>
              {sourceTag ? (
                <p className="settings-hint">
                  Source locale: {resolveLocaleName(sourceTag)} (<code>{sourceTag}</code>)
                </p>
              ) : null}
              <div className="settings-field">
                <LocaleMultiSelect
                  label="Target locales"
                  options={localeOptions}
                  selectedTags={selectedTags}
                  onChange={(tags) => {
                    setDraft(tags);
                    save.reset();
                  }}
                  disabled={disabled}
                  showAllSelectedSummary={false}
                />
                <p className="settings-hint">
                  Leave empty to remove all target locales. To remove an inherited parent locale,
                  remove its dependent locales too.
                </p>
              </div>
              {settings.isLoading || locales.isLoading ? (
                <p className="settings-hint" role="status">
                  Loading translation locales…
                </p>
              ) : null}
              {settings.isError || locales.isError ? (
                <div className="settings-field">
                  <p className="settings-hint is-error" role="alert">
                    {settings.error?.message ?? locales.error?.message ?? 'Could not load locales.'}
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
              {save.isError ? (
                <p className="settings-hint is-error" role="alert">
                  {save.error.message}
                </p>
              ) : null}
              <div className="settings-actions">
                <button
                  type="button"
                  className="settings-button settings-button--primary"
                  disabled={disabled || !dirty}
                  onClick={() => save.mutate(selectedTags)}
                >
                  {save.isPending ? 'Saving…' : 'Save changes'}
                </button>
                <button
                  type="button"
                  className="settings-button settings-button--ghost"
                  disabled={disabled || draft === null}
                  onClick={() => {
                    setDraft(null);
                    save.reset();
                  }}
                >
                  Reset draft
                </button>
              </div>
              {save.isSuccess || dirty ? (
                <p className="settings-hint" role="status">
                  {dirty ? 'You have unsaved changes.' : 'Changes saved.'}
                </p>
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
                  saveContext.reset();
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
                  <p className="settings-hint" role="status">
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
                      disabled={context.isFetching || saveContext.isPending}
                      onClick={() => void context.refetch()}
                    >
                      Retry context
                    </button>
                  </div>
                </div>
              ) : null}
              {saveContext.isError ? (
                <p className="settings-hint is-error" role="alert">
                  {saveContext.error.message}
                </p>
              ) : null}
              <div className="settings-actions">
                <button
                  type="button"
                  className="settings-button settings-button--primary"
                  disabled={contextDisabled || !contextDirty}
                  onClick={() => saveContext.mutate(selectedContext)}
                >
                  {saveContext.isPending ? 'Saving context…' : 'Save context'}
                </button>
                <button
                  type="button"
                  className="settings-button settings-button--ghost"
                  disabled={contextDisabled || contextDraft === undefined}
                  onClick={() => {
                    setContextDraft(undefined);
                    saveContext.reset();
                  }}
                >
                  Reset context draft
                </button>
              </div>
              {saveContext.isSuccess || contextDirty ? (
                <p className="settings-hint" role="status">
                  {contextDirty ? 'You have unsaved context changes.' : 'Context saved.'}
                </p>
              ) : null}
            </section>
            <section className="settings-card" aria-labelledby="repository-generation-title">
              <div className="settings-card__header">
                <h2 id="repository-generation-title">File generation / pull</h2>
              </div>
              <p className="settings-page__hint">
                Exclusions prevent localized file generation. Translation and review remain
                available, and existing generated files are not deleted. Rules also apply to locales
                added later.
              </p>
              <div
                className="settings-field"
                role="group"
                aria-label="Global generation exclusions"
              >
                <span className="settings-field__label">Global exclusions</span>
                <p className="settings-hint">
                  {globalGeneration.data !== undefined
                    ? globalGeneration.data.join(', ') || 'None'
                    : 'Unavailable'}
                </p>
                <p className="settings-hint">
                  These apply to all repositories and cannot be re-enabled here.{' '}
                  <Link to="/settings/system/generation">Manage global exclusions</Link>.
                </p>
              </div>
              <div className="settings-field">
                <span className="settings-field__label">Additional repository exclusions</span>
                <LocaleMultiSelect
                  label="Additional repository exclusions"
                  buttonAriaLabel="Additional repository exclusions"
                  options={generationOptions}
                  selectedTags={selectedExclusions}
                  onChange={(tags) => {
                    setGenerationDraft(tags);
                    saveGeneration.reset();
                  }}
                  disabled={generationDisabled}
                  showAllSelectedSummary={false}
                />
              </div>
              <p className="settings-hint">
                Clearing these removes only repository exclusions. Global exclusions still apply.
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
                    ? 'Unavailable until both exclusion lists load.'
                    : effectiveExclusions.join(', ') || 'None'}
                </p>
              </div>
              <p className="settings-hint is-warning">
                Parallel pulls skip excluded locales. Other pulls fail if they request an excluded
                locale.
              </p>
              {generation.isLoading || globalGeneration.isLoading ? (
                <p className="settings-hint" role="status">
                  Loading generation exclusions…
                </p>
              ) : null}
              {generation.isError || globalGeneration.isError ? (
                <div className="settings-field">
                  <p className="settings-hint is-error" role="alert">
                    {generation.error?.message ?? globalGeneration.error?.message}
                  </p>
                  <div className="settings-actions">
                    <button
                      type="button"
                      className="settings-button settings-button--ghost"
                      disabled={
                        generation.isFetching ||
                        globalGeneration.isFetching ||
                        saveGeneration.isPending
                      }
                      onClick={() => {
                        if (generation.isError) void generation.refetch();
                        if (globalGeneration.isError) void globalGeneration.refetch();
                      }}
                    >
                      Retry generation exclusions
                    </button>
                  </div>
                </div>
              ) : null}
              {!generationSourceTag && !settings.isLoading ? (
                <p className="settings-hint">
                  Load translation locales above to identify the protected source locale before
                  editing exclusions.
                </p>
              ) : null}
              {saveGeneration.isError ? (
                <p className="settings-hint is-error" role="alert">
                  {saveGeneration.error.message}
                </p>
              ) : null}
              <div className="settings-actions">
                <button
                  type="button"
                  className="settings-button settings-button--primary"
                  disabled={generationDisabled || !generationDirty}
                  onClick={() => saveGeneration.mutate(selectedExclusions)}
                >
                  {saveGeneration.isPending ? 'Saving exclusions…' : 'Save exclusions'}
                </button>
                <button
                  type="button"
                  className="settings-button settings-button--ghost"
                  disabled={generationDisabled || generationDraft === null}
                  onClick={() => {
                    setGenerationDraft(null);
                    saveGeneration.reset();
                  }}
                >
                  Reset exclusions draft
                </button>
              </div>
              {saveGeneration.isSuccess || generationDirty ? (
                <p className="settings-hint" role="status">
                  {generationDirty ? 'You have unsaved exclusion changes.' : 'Exclusions saved.'}
                </p>
              ) : null}
            </section>
          </>
        )}
      </div>
    </div>
  );
}
