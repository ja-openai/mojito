import './settings-page.css';

import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { type ReactNode, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { Navigate } from 'react-router-dom';

import { configurationHistoryQueryKey } from '../../api/configuration-history';
import {
  fetchGenerationExcludedLocales,
  updateGenerationExcludedLocales,
} from '../../api/generation-settings';
import {
  type GlobalRepositoryLocaleSettings,
  updateGlobalRepositoryLocaleSettings,
} from '../../api/repository-settings';
import {
  applyGlobalTranslationLocales,
  fetchGlobalTranslationLocales,
  updateGlobalTranslationLocales,
} from '../../api/translation-locales';
import { LocaleMultiSelect } from '../../components/LocaleMultiSelect';
import { useLocales } from '../../hooks/useLocales';
import { REPOSITORIES_QUERY_KEY } from '../../hooks/useRepositories';
import { useUser } from '../../hooks/useUser';
import { hasSameSet } from '../../utils/arraySelection';
import { useLocaleDisplayNameResolver } from '../../utils/localeDisplayNames';
import { ApplyGlobalLocalesDialog } from './ApplyGlobalLocalesDialog';
import { ConfigurationHistory } from './ConfigurationHistory';
import { SettingsActionsFooter } from './SettingsActionsFooter';
import { SettingsSubpageHeader } from './SettingsSubpageHeader';

const LOCALE_SETTINGS = {
  generation: {
    field: 'generationExcludedLocaleTags',
    title: 'Localized file generation',
    globalLabel: 'Global generation exclusions',
    label: 'Excluded locales',
    description:
      'Choose the file generation exclusions for repositories using the global list. Translations and review remain available, and existing generated files are kept.',
    hint: 'Leave empty to remove exclusions for inheriting repositories.',
    queryKey: ['generation-excluded-locales'],
    load: fetchGenerationExcludedLocales,
    invalidate: [['repository-generation-excluded-locales']],
  },
  translation: {
    field: 'targetLocaleTags',
    title: 'Global translation locales',
    globalLabel: 'Global translation locales',
    label: 'Translation locales',
    description:
      'Saving updates the target locales of repositories that use the global list. Repositories with an override keep their own list.',
    hint: "Each repository's source locale is excluded automatically. An empty list leaves inheriting repositories with no target locales.",
    queryKey: ['global-translation-locales'],
    load: fetchGlobalTranslationLocales,
    invalidate: [['repository-target-locales'], REPOSITORIES_QUERY_KEY],
  },
} as const;

type LocaleSetting = keyof typeof LOCALE_SETTINGS;
const EMPTY_LOCALES: string[] = [];

export function AdminGlobalLocaleSettingsPage({ setting }: { setting: LocaleSetting }) {
  const user = useUser();
  if (user.role !== 'ROLE_ADMIN') return <Navigate to="/settings/me" replace />;
  return <GlobalRepositoryLocaleEditors key={setting} setting={setting} />;
}

function useLocaleSetting(setting: LocaleSetting, initiallyActive: boolean) {
  const config = LOCALE_SETTINGS[setting];
  const client = useQueryClient();
  const [active, setActive] = useState(initiallyActive);
  const [draft, setDraft] = useState<string[] | null>(null);
  const query = useQuery({
    queryKey: config.queryKey,
    queryFn: config.load,
    enabled: active,
    staleTime: 30_000,
  });
  const selectedTags = draft ?? query.data ?? EMPTY_LOCALES;
  return {
    active,
    activate: () => setActive(true),
    query,
    selectedTags,
    dirty: draft !== null && query.data !== undefined && !hasSameSet(draft, query.data),
    setDraft,
    async accept(saved: string[]) {
      await client.cancelQueries({ queryKey: config.queryKey });
      client.setQueryData(config.queryKey, saved);
      setDraft(null);
      void client.invalidateQueries({ queryKey: configurationHistoryQueryKey(setting) });
      for (const queryKey of config.invalidate) void client.invalidateQueries({ queryKey });
    },
  };
}

export function GlobalRepositoryLocaleEditors({ setting }: { setting?: LocaleSetting }) {
  const inline = setting === undefined;
  const queryClient = useQueryClient();
  const translation = useLocaleSetting('translation', setting === 'translation');
  const generation = useLocaleSetting('generation', setting === 'generation');
  const locales = useLocales();
  const [applyOpen, setApplyOpen] = useState(false);
  const applyTrigger = useRef<HTMLButtonElement>(null);
  const restoreApplyFocus = useRef(false);
  const save = useMutation({
    mutationFn: async (changes: GlobalRepositoryLocaleSettings) => {
      if (setting === 'translation' && changes.targetLocaleTags) {
        return { targetLocaleTags: await updateGlobalTranslationLocales(changes.targetLocaleTags) };
      }
      if (setting === 'generation' && changes.generationExcludedLocaleTags) {
        return {
          generationExcludedLocaleTags: await updateGenerationExcludedLocales(
            changes.generationExcludedLocaleTags,
          ),
        };
      }
      return updateGlobalRepositoryLocaleSettings(changes);
    },
    onSuccess: async (saved) => {
      await Promise.all([
        saved.targetLocaleTags && translation.accept(saved.targetLocaleTags),
        saved.generationExcludedLocaleTags && generation.accept(saved.generationExcludedLocaleTags),
      ]);
    },
  });
  const apply = useMutation({
    mutationFn: applyGlobalTranslationLocales,
    onSuccess: async ({ repositoryIds, globalLocaleTags }) => {
      const config = LOCALE_SETTINGS.translation;
      await queryClient.cancelQueries({ queryKey: config.queryKey });
      queryClient.setQueryData(config.queryKey, globalLocaleTags);
      for (const queryKey of config.invalidate) void queryClient.invalidateQueries({ queryKey });
      for (const id of repositoryIds) {
        void queryClient.invalidateQueries({ queryKey: configurationHistoryQueryKey(id) });
      }
    },
  });
  const busy = save.isPending || apply.isPending;
  const localePickerDisabled = locales.data === undefined || locales.isError || busy;
  const applyDisabled =
    localePickerDisabled ||
    translation.query.data === undefined ||
    translation.query.isError ||
    translation.dirty;

  function closeApplyDialog() {
    restoreApplyFocus.current = true;
    setApplyOpen(false);
  }

  useLayoutEffect(() => {
    if (restoreApplyFocus.current && !applyOpen && !applyDisabled) {
      applyTrigger.current?.focus();
      restoreApplyFocus.current = false;
    }
  }, [applyOpen, applyDisabled]);

  const appliedCount = apply.data?.repositoryIds.length;
  const applyMessage =
    appliedCount === undefined
      ? undefined
      : appliedCount === 1
        ? '1 repository now uses the global locale list.'
        : `${appliedCount} repositories now use the global locale list.`;
  const applyButton = (
    <button
      ref={applyTrigger}
      type="button"
      className="settings-button settings-button--ghost"
      aria-haspopup="dialog"
      disabled={applyDisabled}
      title={
        translation.dirty ? 'Save or discard your changes to the global list first.' : undefined
      }
      onClick={() => {
        apply.reset();
        save.reset();
        setApplyOpen(true);
      }}
    >
      Apply to repositories…
    </button>
  );
  const actions = (
    <SettingsActionsFooter
      scope={inline ? 'global repository settings' : undefined}
      dirty={translation.dirty || generation.dirty}
      pending={save.isPending}
      saved={save.isSuccess}
      error={save.error?.message}
      idleMessage={inline ? undefined : applyMessage}
      saveDisabled={
        localePickerDisabled ||
        (translation.dirty && translation.query.isError) ||
        (generation.dirty && generation.query.isError)
      }
      discardDisabled={apply.isPending}
      onSave={() =>
        save.mutate({
          targetLocaleTags: translation.dirty ? translation.selectedTags : undefined,
          generationExcludedLocaleTags: generation.dirty ? generation.selectedTags : undefined,
        })
      }
      onDiscard={() => {
        translation.setDraft(null);
        generation.setDraft(null);
        save.reset();
      }}
    >
      {setting === 'translation' && applyButton}
    </SettingsActionsFooter>
  );

  function renderEditor(name: LocaleSetting) {
    const editor = name === 'translation' ? translation : generation;
    const fields = editor.active && (
      <LocaleSettingFields
        setting={name}
        inline={inline}
        editor={editor}
        locales={locales}
        busy={busy}
        onChange={(tags) => {
          editor.setDraft(tags);
          save.reset();
          apply.reset();
        }}
      >
        {inline && name === 'translation' && (
          <>
            {applyButton}
            {applyMessage && (
              <span role="status" className="settings-hint">
                {applyMessage}
              </span>
            )}
          </>
        )}
      </LocaleSettingFields>
    );
    if (!inline) return fields;
    return (
      <details
        onToggle={(event) => {
          if (event.currentTarget.open) editor.activate();
        }}
      >
        <summary className="repository-globals__row">{LOCALE_SETTINGS[name].globalLabel}</summary>
        {fields && <div className="repository-globals__editor">{fields}</div>}
      </details>
    );
  }

  const applyDialog = applyOpen && translation.query.data && (
    <ApplyGlobalLocalesDialog
      savedTags={translation.query.data}
      pending={apply.isPending}
      error={apply.error?.message}
      onClose={closeApplyDialog}
      onApply={(ids) => apply.mutate(ids, { onSuccess: closeApplyDialog })}
    />
  );

  if (!setting) {
    return (
      <>
        {renderEditor('translation')}
        {renderEditor('generation')}
        {(translation.active || generation.active) && actions}
        {applyDialog}
      </>
    );
  }
  return (
    <div className="settings-subpage settings-editor">
      <SettingsSubpageHeader
        backTo="/settings/system/repositories"
        backLabel="Back to repository settings"
        context="Repository settings"
        title={LOCALE_SETTINGS[setting].title}
      />
      <div className="settings-editor__scroll">
        <div className="settings-page">{renderEditor(setting)}</div>
      </div>
      {actions}
      {applyDialog}
    </div>
  );
}

function LocaleSettingFields({
  setting,
  inline,
  editor,
  locales,
  busy,
  onChange,
  children,
}: {
  setting: LocaleSetting;
  inline: boolean;
  editor: ReturnType<typeof useLocaleSetting>;
  locales: ReturnType<typeof useLocales>;
  busy: boolean;
  onChange: (tags: string[]) => void;
  children: ReactNode;
}) {
  const config = LOCALE_SETTINGS[setting];
  const { query: settings, selectedTags } = editor;
  const disabled =
    settings.data === undefined ||
    settings.isError ||
    locales.data === undefined ||
    locales.isError ||
    busy;
  const resolveLocaleName = useLocaleDisplayNameResolver();
  const options = useMemo(
    () =>
      [...new Set([...(locales.data ?? []).map((locale) => locale.bcp47Tag), ...selectedTags])]
        .sort((first, second) => first.localeCompare(second))
        .map((tag) => ({ tag, label: resolveLocaleName(tag) })),
    [locales.data, resolveLocaleName, selectedTags],
  );
  return (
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
            className="settings-locale-select"
            label={config.label}
            buttonAriaLabel={config.label}
            options={options}
            selectedTags={selectedTags}
            onChange={onChange}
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
            onClick={() => onChange([])}
          >
            Clear selection
          </button>
          {children}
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
          const tags = values[config.field];
          if (tags) onChange(tags);
        }}
      />
    </>
  );
}
