import './settings-page.css';

import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { Navigate } from 'react-router-dom';

import { configurationHistoryQueryKey } from '../../api/configuration-history';
import {
  fetchGenerationExcludedLocales,
  updateGenerationExcludedLocales,
} from '../../api/generation-settings';
import {
  fetchGlobalTranslationLocales,
  updateGlobalTranslationLocales,
} from '../../api/translation-locales';
import { LocaleMultiSelect } from '../../components/LocaleMultiSelect';
import { useLocales } from '../../hooks/useLocales';
import { REPOSITORIES_QUERY_KEY } from '../../hooks/useRepositories';
import { useUser } from '../../hooks/useUser';
import { hasSameSet } from '../../utils/arraySelection';
import { useLocaleDisplayNameResolver } from '../../utils/localeDisplayNames';
import { ConfigurationHistory } from './ConfigurationHistory';
import { SettingsActionsFooter } from './SettingsActionsFooter';
import { SettingsSubpageHeader } from './SettingsSubpageHeader';

const LOCALE_SETTINGS = {
  generation: {
    title: 'Localized file generation',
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

function LocaleSettingsForm({ setting }: { setting: LocaleSetting }) {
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
  const disabled = settings.data === undefined || locales.data === undefined || save.isPending;

  function changeSelection(tags: string[]) {
    setDraft(tags);
    save.reset();
  }

  return (
    <div className="settings-subpage settings-editor">
      <SettingsSubpageHeader
        backTo="/settings/system"
        backLabel="Back to system settings"
        context="System settings"
        title={config.title}
      />
      <div className="settings-editor__scroll">
        <div className="settings-page">
          <section className="settings-card" aria-labelledby="locale-list-title">
            <div className="settings-card__header">
              <h2 id="locale-list-title">{config.label}</h2>
            </div>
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
                    disabled={settings.isFetching || locales.isFetching || save.isPending}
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
          </section>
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
        </div>
      </div>
      <SettingsActionsFooter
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
    </div>
  );
}
