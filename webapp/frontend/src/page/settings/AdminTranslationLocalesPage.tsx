import './settings-page.css';

import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { Navigate } from 'react-router-dom';

import {
  applyGlobalTranslationLocales,
  fetchGlobalTranslationLocales,
  updateGlobalTranslationLocales,
} from '../../api/translation-locales';
import { LocaleMultiSelect } from '../../components/LocaleMultiSelect';
import { RepositoryMultiSelect } from '../../components/RepositoryMultiSelect';
import { useLocales } from '../../hooks/useLocales';
import { REPOSITORIES_QUERY_KEY, useRepositories } from '../../hooks/useRepositories';
import { useUser } from '../../hooks/useUser';
import { hasSameSet } from '../../utils/arraySelection';
import { useLocaleDisplayNameResolver } from '../../utils/localeDisplayNames';
import {
  useRepositorySelection,
  useRepositorySelectionOptions,
} from '../../utils/repositorySelection';
import { ConfigurationHistory } from './ConfigurationHistory';
import { SettingsActionsFooter } from './SettingsActionsFooter';
import { SettingsSubpageHeader } from './SettingsSubpageHeader';

const QUERY_KEY = ['global-translation-locales'];
const EMPTY_LOCALES: string[] = [];

export function AdminTranslationLocalesPage() {
  const user = useUser();
  if (user.role !== 'ROLE_ADMIN') {
    return <Navigate to="/settings/me" replace />;
  }
  return <TranslationLocalesForm />;
}

function TranslationLocalesForm() {
  const queryClient = useQueryClient();
  const settings = useQuery({
    queryKey: QUERY_KEY,
    queryFn: fetchGlobalTranslationLocales,
    staleTime: 30_000,
  });
  const locales = useLocales();
  const repositories = useRepositories();
  const repositoryNames = useMemo(
    () => new Map(repositories.data?.map((repository) => [repository.id, repository.name])),
    [repositories.data],
  );
  const allRepositoryOptions = useRepositorySelectionOptions(repositories.data);
  const repositoryOptions = useMemo(
    () => allRepositoryOptions.filter((repository) => !repository.isGlossary),
    [allRepositoryOptions],
  );
  const repositorySelection = useRepositorySelection({ options: repositoryOptions });
  const resolveLocaleName = useLocaleDisplayNameResolver();
  const [draft, setDraft] = useState<string[] | null>(null);
  const selectedTags = draft ?? settings.data ?? EMPTY_LOCALES;
  const dirty = settings.data !== undefined && !hasSameSet(selectedTags, settings.data);
  const options = useMemo(
    () =>
      [...new Set([...(locales.data ?? []).map((locale) => locale.bcp47Tag), ...selectedTags])]
        .sort((first, second) => first.localeCompare(second))
        .map((tag) => ({ tag, label: resolveLocaleName(tag) })),
    [locales.data, resolveLocaleName, selectedTags],
  );
  const save = useMutation({
    mutationFn: updateGlobalTranslationLocales,
    onSuccess: async (saved) => {
      await queryClient.cancelQueries({ queryKey: QUERY_KEY });
      queryClient.setQueryData(QUERY_KEY, saved);
      setDraft(null);
      void queryClient.invalidateQueries({ queryKey: ['repository-target-locales'] });
      void queryClient.invalidateQueries({ queryKey: REPOSITORIES_QUERY_KEY });
      void queryClient.invalidateQueries({ queryKey: ['configuration-history'] });
    },
  });
  const apply = useMutation({
    mutationFn: applyGlobalTranslationLocales,
    onSuccess: async (result) => {
      await queryClient.cancelQueries({ queryKey: QUERY_KEY });
      queryClient.setQueryData(QUERY_KEY, result.globalLocaleTags);
      setDraft(null);
      repositorySelection.setSelection([]);
      void queryClient.invalidateQueries({ queryKey: ['repository-target-locales'] });
      void queryClient.invalidateQueries({ queryKey: REPOSITORIES_QUERY_KEY });
      void queryClient.invalidateQueries({ queryKey: ['configuration-history'] });
    },
  });
  const busy = save.isPending || apply.isPending;
  const disabled =
    settings.data === undefined ||
    settings.isError ||
    locales.data === undefined ||
    locales.isError ||
    busy;
  const repositoriesDisabled = repositories.data === undefined || repositories.isError || busy;
  const applyDisabled =
    disabled || repositoriesDisabled || dirty || repositorySelection.selectedIds.length === 0;

  function changeSelection(tags: string[]) {
    setDraft(tags);
    save.reset();
  }

  function changeRepositories(ids: number[]) {
    repositorySelection.onChangeSelection(ids);
    apply.reset();
  }

  return (
    <div className="settings-subpage settings-editor">
      <SettingsSubpageHeader
        backTo="/settings/system"
        backLabel="Back to system settings"
        context="System settings"
        title="Global translation locales"
      />
      <div className="settings-editor__scroll">
        <div className="settings-page">
          <section className="settings-card" aria-labelledby="translation-locales-title">
            <div className="settings-card__header">
              <h2 id="translation-locales-title">Translation locales</h2>
            </div>
            <p className="settings-page__hint">
              Choose the target locales for repositories using the global list. Saving updates those
              repositories. Repository overrides keep their own complete locale list.
            </p>
            <div className="settings-field">
              <LocaleMultiSelect
                label="Translation locales"
                buttonAriaLabel="Translation locales"
                options={options}
                selectedTags={selectedTags}
                onChange={changeSelection}
                disabled={disabled}
                showAllSelectedSummary={false}
              />
              <p className="settings-hint">
                Each repository's source locale is excluded automatically. An empty global list
                leaves inheriting repositories with no target locales.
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
                  {settings.error?.message ?? locales.error?.message ?? 'Could not load settings.'}
                </p>
                <div className="settings-actions">
                  <button
                    type="button"
                    className="settings-button settings-button--ghost"
                    disabled={settings.isFetching || locales.isFetching || busy}
                    onClick={() => {
                      if (settings.isError) void settings.refetch();
                      if (locales.isError) void locales.refetch();
                    }}
                  >
                    Retry
                  </button>
                </div>
              </div>
            ) : null}
          </section>
          <section className="settings-card" aria-labelledby="apply-translation-locales-title">
            <div className="settings-card__header">
              <h2 id="apply-translation-locales-title">Apply global locales to repositories</h2>
            </div>
            <p className="settings-page__hint">
              Replace the selected repositories' locale overrides with the saved global list. These
              repositories will also follow future changes to the global list.
            </p>
            <p className="settings-hint" role="group" aria-label="Saved global translation locales">
              Saved global locales:{' '}
              {settings.data === undefined
                ? 'Unavailable'
                : settings.data.length > 0
                  ? settings.data.join(', ')
                  : 'None — selected repositories will have no target locales.'}
            </p>
            <div className="settings-field">
              <RepositoryMultiSelect
                options={repositoryOptions}
                selectedIds={repositorySelection.selectedIds}
                onChange={changeRepositories}
                disabled={repositoriesDisabled}
              />
              <p className="settings-hint">
                {repositorySelection.selectedIds.length}{' '}
                {repositorySelection.selectedIds.length === 1 ? 'repository' : 'repositories'}
                {' selected. Any locale overrides on these repositories will be removed. '}
                Each repository's source locale is excluded automatically. Glossary repositories are
                not included.
              </p>
            </div>
            {repositories.isLoading ? (
              <p className="settings-hint" role="status">
                Loading repositories…
              </p>
            ) : null}
            {repositories.isError ? (
              <div className="settings-field">
                <p className="settings-hint is-error" role="alert">
                  {repositories.error.message}
                </p>
                <button
                  type="button"
                  className="settings-button settings-button--ghost"
                  disabled={repositories.isFetching || busy}
                  onClick={() => void repositories.refetch()}
                >
                  Retry repositories
                </button>
              </div>
            ) : null}
            {dirty ? (
              <p className="settings-hint">
                Save or discard the global locale draft before applying.
              </p>
            ) : null}
            {apply.isError ? (
              <p className="settings-hint is-error" role="alert">
                {apply.error.message}
              </p>
            ) : null}
            <div className="settings-actions settings-actions--wrap">
              <button
                type="button"
                className="settings-button settings-button--primary"
                disabled={applyDisabled}
                onClick={() => apply.mutate(repositorySelection.selectedIds)}
              >
                {apply.isPending ? 'Applying…' : 'Apply saved global locales'}
              </button>
            </div>
            {apply.isSuccess ? (
              <p className="settings-hint" role="status">
                Applied the saved global list to {apply.data.repositoryIds.length}{' '}
                {apply.data.repositoryIds.length === 1 ? 'repository' : 'repositories'}. Selected
                repositories now inherit global translation locales.
              </p>
            ) : null}
          </section>
          <ConfigurationHistory
            repositoryNames={repositoryNames}
            currentValues={{ targetLocaleTags: selectedTags }}
            onRestore={(values) => {
              if (!disabled && values.targetLocaleTags != null)
                changeSelection(values.targetLocaleTags);
            }}
            restoreDisabled={disabled}
            hasUnsavedChanges={dirty}
          />
        </div>
      </div>
      <SettingsActionsFooter
        dirty={dirty}
        pending={save.isPending}
        saved={save.isSuccess}
        error={save.error?.message}
        saveDisabled={disabled}
        discardDisabled={busy}
        onDiscard={() => {
          setDraft(null);
          save.reset();
        }}
        onSave={() => save.mutate(selectedTags)}
      />
    </div>
  );
}
