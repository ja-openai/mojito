import './settings-page.css';

import {
  useMutation,
  type UseMutationResult,
  useQuery,
  useQueryClient,
} from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { Navigate } from 'react-router-dom';

import { configurationHistoryQueryKey } from '../../api/configuration-history';
import {
  fetchGenerationExcludedLocales,
  updateGenerationExcludedLocales,
} from '../../api/generation-settings';
import {
  applyGlobalTranslationLocales,
  type ApplyGlobalTranslationLocalesResult,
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

const LOCALE_SETTINGS = {
  generation: {
    title: 'Localized file generation',
    globalLabel: 'Global generation exclusions',
    label: 'Excluded locales',
    description:
      'Choose the file generation exclusions for repositories using the global list. Translations and review remain available, and existing generated files are kept.',
    hint: 'Leave empty to remove exclusions for inheriting repositories.',
    queryKey: ['generation-excluded-locales'],
    load: fetchGenerationExcludedLocales,
    save: updateGenerationExcludedLocales,
    invalidate: [['repository-generation-excluded-locales']],
  },
  translation: {
    title: 'Global translation locales',
    globalLabel: 'Global translation locales',
    label: 'Translation locales',
    description:
      'Saving updates the target locales of repositories that use the global list. Repositories with an override keep their own list.',
    hint: "Each repository's source locale is excluded automatically. An empty list leaves inheriting repositories with no target locales.",
    queryKey: ['global-translation-locales'],
    load: fetchGlobalTranslationLocales,
    save: updateGlobalTranslationLocales,
    invalidate: [['repository-target-locales'], REPOSITORIES_QUERY_KEY],
  },
};

type LocaleSetting = keyof typeof LOCALE_SETTINGS;
const EMPTY_LOCALES: string[] = [];

export function AdminGlobalLocaleSettingsPage({ setting }: { setting: LocaleSetting }) {
  const user = useUser();
  if (user.role !== 'ROLE_ADMIN') return <Navigate to="/settings/me" replace />;
  return <LocaleSettingsForm key={setting} setting={setting} />;
}

export function GlobalRepositoryLocaleEditor({ setting }: { setting: LocaleSetting }) {
  const [opened, setOpened] = useState(false);
  return (
    <details
      onToggle={(event) => {
        if (event.currentTarget.open) setOpened(true);
      }}
    >
      <summary className="repository-globals__row">{LOCALE_SETTINGS[setting].globalLabel}</summary>
      {opened && (
        <div className="repository-globals__editor">
          <LocaleSettingsForm setting={setting} inline />
        </div>
      )}
    </details>
  );
}

function LocaleSettingsForm({
  setting,
  inline = false,
}: {
  setting: LocaleSetting;
  inline?: boolean;
}) {
  const config = LOCALE_SETTINGS[setting];
  const queryClient = useQueryClient();
  const settings = useQuery({
    queryKey: config.queryKey,
    queryFn: config.load,
    staleTime: 30_000,
  });
  const locales = useLocales();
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
    mutationFn: config.save,
    onSuccess: async (saved) => {
      await queryClient.cancelQueries({ queryKey: config.queryKey });
      queryClient.setQueryData(config.queryKey, saved);
      setDraft(null);
      void queryClient.invalidateQueries({ queryKey: configurationHistoryQueryKey(setting) });
      for (const queryKey of config.invalidate) void queryClient.invalidateQueries({ queryKey });
    },
  });
  const apply = useMutation({
    mutationFn: applyGlobalTranslationLocales,
    onSuccess: async ({ repositoryIds, globalLocaleTags }) => {
      await queryClient.cancelQueries({ queryKey: config.queryKey });
      queryClient.setQueryData(config.queryKey, globalLocaleTags);
      for (const queryKey of config.invalidate) void queryClient.invalidateQueries({ queryKey });
      for (const id of repositoryIds) {
        void queryClient.invalidateQueries({ queryKey: configurationHistoryQueryKey(id) });
      }
    },
  });
  const busy = save.isPending || apply.isPending;
  const disabled =
    settings.data === undefined ||
    settings.isError ||
    locales.data === undefined ||
    locales.isError ||
    busy;

  function changeSelection(tags: string[]) {
    setDraft(tags);
    save.reset();
  }

  const actions = (
    <SettingsActionsFooter
      scope={inline ? config.globalLabel.toLowerCase() : undefined}
      dirty={dirty}
      pending={save.isPending}
      saved={save.isSuccess}
      error={save.error?.message}
      saveDisabled={disabled}
      onSave={() => save.mutate(selectedTags)}
      onDiscard={() => {
        setDraft(null);
        save.reset();
      }}
    />
  );

  const fields = (
    <>
      <section className="settings-card" aria-label={inline ? config.globalLabel : config.label}>
        {!inline && (
          <div className="settings-card__header">
            <h2>{config.label}</h2>
          </div>
        )}
        <p className="settings-page__hint">{config.description}</p>
        {setting === 'generation' && (
          <p className="settings-hint is-warning">
            Parallel pulls skip excluded locales. Other pulls fail if they request an excluded
            locale.
          </p>
        )}
        <div className="settings-field">
          <LocaleMultiSelect
            label={config.label}
            buttonAriaLabel={config.label}
            options={options}
            selectedTags={selectedTags}
            onChange={changeSelection}
            disabled={disabled}
            showAllSelectedSummary={false}
          />
          <p className="settings-hint">{config.hint}</p>
        </div>
        {settings.isLoading || locales.isLoading ? (
          <p className="settings-hint" role="status">
            Loading locales…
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
        <div className="settings-actions">
          <button
            type="button"
            className="settings-button settings-button--ghost"
            disabled={disabled || selectedTags.length === 0}
            onClick={() => changeSelection([])}
          >
            Clear selection
          </button>
        </div>
        {inline && actions}
      </section>
      {setting === 'translation' && (
        <ApplyGlobalLocales
          savedTags={settings.data}
          dirty={dirty}
          disabled={disabled}
          apply={apply}
        />
      )}
      <ConfigurationHistory
        scope={setting}
        currentValues={
          setting === 'translation'
            ? { targetLocaleTags: selectedTags }
            : { generationExcludedLocaleTags: selectedTags }
        }
        restoreDisabled={disabled}
        onRestore={(values) => {
          const tags =
            setting === 'translation'
              ? values.targetLocaleTags
              : values.generationExcludedLocaleTags;
          if (tags) changeSelection(tags);
        }}
      />
    </>
  );

  if (inline) return fields;
  return (
    <div className="settings-subpage settings-editor">
      <SettingsSubpageHeader
        backTo="/settings/system/repositories"
        backLabel="Back to repository settings"
        context="Repository settings"
        title={config.title}
      />
      <div className="settings-editor__scroll">
        <div className="settings-page">{fields}</div>
      </div>
      {actions}
    </div>
  );
}

function ApplyGlobalLocales({
  savedTags,
  dirty,
  disabled,
  apply,
}: {
  savedTags?: string[];
  dirty: boolean;
  disabled: boolean;
  apply: UseMutationResult<ApplyGlobalTranslationLocalesResult, Error, number[]>;
}) {
  const repositories = useRepositories();
  const options = useRepositorySelectionOptions(repositories.data);
  const eligible = useMemo(() => options.filter((repository) => !repository.isGlossary), [options]);
  const { selectedIds, setSelection } = useRepositorySelection({ options: eligible });
  const unavailable = disabled || !repositories.data || repositories.isError;
  return (
    <section className="settings-card" aria-labelledby="apply-global-locales-title">
      <div className="settings-card__header">
        <h2 id="apply-global-locales-title">Apply global locales to repositories</h2>
      </div>
      <p className="settings-page__hint">
        Selected repositories will give up their own locale lists and follow future changes to the
        global list.
      </p>
      <p className="settings-hint" role="group" aria-label="Saved global translation locales">
        {savedTags === undefined
          ? 'Loading saved locales…'
          : savedTags.length
            ? `Saved global locales: ${savedTags.join(', ')}`
            : 'The saved list is empty. Selected repositories will have no target locales.'}
      </p>
      <RepositoryMultiSelect
        options={eligible}
        selectedIds={selectedIds}
        onChange={(ids) => {
          setSelection(ids);
          apply.reset();
        }}
        disabled={unavailable}
      />
      {repositories.isError && (
        <div className="settings-actions">
          <span className="settings-hint is-error" role="alert">
            {repositories.error.message}
          </span>
          <button
            type="button"
            className="settings-button settings-button--ghost"
            disabled={repositories.isFetching}
            onClick={() => void repositories.refetch()}
          >
            Retry repositories
          </button>
        </div>
      )}
      {dirty && (
        <p className="settings-hint">
          Save or discard your edits to the global list before applying it.
        </p>
      )}
      {apply.isError && (
        <p className="settings-hint is-error" role="alert">
          {apply.error.message}
        </p>
      )}
      <div className="settings-actions">
        <button
          type="button"
          className="settings-button settings-button--ghost"
          disabled={unavailable || dirty || !selectedIds.length}
          onClick={() => apply.mutate(selectedIds, { onSuccess: () => setSelection([]) })}
        >
          {apply.isPending ? 'Applying…' : 'Apply saved global locales'}
        </button>
      </div>
      {apply.isSuccess && (
        <p className="settings-hint" role="status">
          {apply.data.repositoryIds.length === 1
            ? '1 repository now uses the global locale list.'
            : `${apply.data.repositoryIds.length} repositories now use the global locale list.`}
        </p>
      )}
    </section>
  );
}
