import './settings-page.css';

import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Fragment, useEffect, useMemo, useState } from 'react';
import { Link, Navigate } from 'react-router-dom';

import {
  type ApiAiTranslateAutomationConfig,
  type ApiAiTranslateAutomationConfigUpdate,
  type ApiAiTranslateAutomationRun,
  type ApiAiTranslateLineageAttempt,
  fetchAiTranslateAutomationConfig,
  fetchAiTranslateAutomationRuns,
  fetchAiTranslateLineageAttempts,
  runAiTranslateAutomationNow,
  updateAiTranslateAutomationConfig,
} from '../../api/ai-translate-automation';
import {
  buildAiTranslateAttemptDetailsUrl,
  buildAiTranslateAttemptPayloadUrl,
} from '../../api/text-units';
import { JsonPayloadModal, type JsonPayloadModalItem } from '../../components/JsonPayloadModal';
import { NumericPresetDropdown } from '../../components/NumericPresetDropdown';
import { RepositoryMultiSelect } from '../../components/RepositoryMultiSelect';
import { SingleSelectDropdown } from '../../components/SingleSelectDropdown';
import { useRepositories } from '../../hooks/useRepositories';
import { useUser } from '../../hooks/useUser';
import { hasSameSet } from '../../utils/arraySelection';
import { useRepositorySelectionOptions } from '../../utils/repositorySelection';
import {
  REPOSITORY_TRANSLATION_MODES,
  TARGET_TRANSLATION_MODES,
  translationPromptHelp,
} from '../ai-translate/translation-modes';
import { AiTranslateRepositoryLocalesField } from './AiTranslateRepositoryLocalesField';
import { SettingsSubpageHeader } from './SettingsSubpageHeader';
import { TRANSLATION_CONTEXT_OPTIONS } from './translation-context-options';

const CRON_PRESETS = [
  { label: 'Off', value: '' },
  { label: 'Every 5 min', value: '0 */5 * * * ?' },
  { label: 'Every 15 min', value: '0 */15 * * * ?' },
  { label: 'Hourly', value: '0 0 * * * ?' },
];

const GLOBAL_TRANSLATION_FIELDS = {
  AUTO: ['Fallback translation prompt', 'Fallback related strings'],
  AUTO_WITH_HINT: ['Preferred translation prompt', 'Preferred related strings'],
  MANUAL: ['Translation prompt', 'Related strings'],
} as const;

const RECENT_RUN_LIMIT_PRESETS = [20, 50, 100];
const DEFAULT_RECENT_RUN_LIMIT = 20;
const CUSTOM_RECENT_RUN_LIMIT_INITIAL_VALUE = 50;
const RUN_LINEAGE_LIMIT = 500;
type AutomationRepositoryMode = 'INCLUDED' | 'EXCLUDED';
type AutomationDraft = Partial<
  Omit<ApiAiTranslateAutomationConfigUpdate, 'sourceTextMaxCountPerLocale'>
> & {
  repositoryMode?: AutomationRepositoryMode;
  sourceTextMaxCountPerLocale?: string;
};

export function AdminAiTranslateAutomationPage() {
  const user = useUser();
  const isAdmin = user.role === 'ROLE_ADMIN';
  const queryClient = useQueryClient();
  const { data: repositories } = useRepositories();
  const repositorySelectionOptions = useRepositorySelectionOptions(repositories ?? []);
  const [draft, setDraft] = useState<AutomationDraft>({});
  function edit(values: AutomationDraft) {
    setDraft((current) => ({ ...current, ...values }));
  }
  const [runHistoryRepositoryIds, setRunHistoryRepositoryIds] = useState<number[]>([]);
  const [runHistoryLimit, setRunHistoryLimit] = useState(DEFAULT_RECENT_RUN_LIMIT);
  const [expandedRunId, setExpandedRunId] = useState<number | null>(null);
  const [hasInitializedRunHistoryRepositories, setHasInitializedRunHistoryRepositories] =
    useState(false);

  const automationConfigQuery = useQuery<ApiAiTranslateAutomationConfig>({
    queryKey: ['ai-translate-automation-config'],
    queryFn: fetchAiTranslateAutomationConfig,
    staleTime: 30_000,
    enabled: isAdmin,
  });
  const saved = automationConfigQuery.data;
  const defaultMode = draft.defaultRecommendationMode ?? saved?.defaultRecommendationMode;
  const defaultModeChanged =
    draft.defaultRecommendationMode !== undefined &&
    draft.defaultRecommendationMode !== saved?.defaultRecommendationMode;
  const savedTranslateType = saved?.translateType ?? 'TARGET_ONLY_NEW';
  const [promptLabel, contextLabel] = GLOBAL_TRANSLATION_FIELDS[defaultMode ?? 'AUTO'];
  const savedContext = saved?.relatedStringsType ?? null;
  const translateTypeChanged =
    draft.translateType !== undefined && draft.translateType !== savedTranslateType;
  const contextChanged =
    draft.relatedStringsType !== undefined && draft.relatedStringsType !== savedContext;
  const recommendationsChanged =
    draft.recommendationsEnabled !== undefined &&
    draft.recommendationsEnabled !== saved?.recommendationsEnabled;
  const automationEnabledDraft = draft.enabled ?? saved?.enabled ?? false;
  const automationRepositoryModeDraft =
    draft.repositoryMode ?? (saved ? getAutomationRepositoryMode(saved) : 'EXCLUDED');
  const automationRepositoryIdsDraft = draft.repositoryIds ?? saved?.repositoryIds ?? [];
  const automationExcludedRepositoryIdsDraft =
    draft.excludedRepositoryIds ?? saved?.excludedRepositoryIds ?? [];
  const automationExcludedLocalesDraft =
    draft.excludedLocaleTagsByRepositoryId ?? saved?.excludedLocaleTagsByRepositoryId ?? {};
  const automationSourceTextMaxDraft =
    draft.sourceTextMaxCountPerLocale ?? String(saved?.sourceTextMaxCountPerLocale ?? 100);
  const automationCronExpressionDraft = draft.cronExpression ?? saved?.cronExpression ?? '';
  const automationRunsQuery = useQuery<ApiAiTranslateAutomationRun[]>({
    queryKey: ['ai-translate-automation-runs', runHistoryRepositoryIds, runHistoryLimit],
    queryFn: () =>
      fetchAiTranslateAutomationRuns({
        repositoryIds: runHistoryRepositoryIds,
        limit: runHistoryLimit,
      }),
    staleTime: 10_000,
    enabled: isAdmin && runHistoryRepositoryIds.length > 0,
  });
  const expandedRun = automationRunsQuery.data?.find((run) => run.id === expandedRunId) ?? null;
  const expandedRunPollableTaskId = expandedRun?.pollableTaskId ?? null;
  const lineageAttemptsQuery = useQuery<ApiAiTranslateLineageAttempt[]>({
    queryKey: ['ai-translate-lineage-attempts', expandedRunPollableTaskId],
    queryFn: () =>
      fetchAiTranslateLineageAttempts({
        pollableTaskIds: expandedRunPollableTaskId == null ? [] : [expandedRunPollableTaskId],
        limit: RUN_LINEAGE_LIMIT,
      }),
    staleTime: 10_000,
    enabled: isAdmin && expandedRunPollableTaskId != null,
  });

  const saveAutomationMutation = useMutation({
    mutationFn: updateAiTranslateAutomationConfig,
    onSuccess: async (nextConfig, update) => {
      queryClient.setQueryData(['ai-translate-automation-config'], nextConfig);
      if (
        update.defaultRecommendationMode !== undefined ||
        update.translateType !== undefined ||
        update.relatedStringsType !== undefined
      ) {
        void queryClient.invalidateQueries({ queryKey: ['repository-translation-context'] });
        void queryClient.invalidateQueries({ queryKey: ['ai-translate-repository-defaults'] });
      }
      await queryClient.invalidateQueries({ queryKey: ['ai-translate-automation-config'] });
      setDraft({});
      await queryClient.invalidateQueries({ queryKey: ['ai-translate-automation-runs'] });
      await queryClient.invalidateQueries({ queryKey: ['ai-translate-lineage-attempts'] });
    },
  });

  const runAutomationMutation = useMutation({
    mutationFn: runAiTranslateAutomationNow,
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['ai-translate-automation-runs'] });
      await queryClient.invalidateQueries({ queryKey: ['ai-translate-lineage-attempts'] });
    },
  });

  useEffect(() => {
    if (hasInitializedRunHistoryRepositories) {
      return;
    }
    if (!repositorySelectionOptions.length) {
      return;
    }
    setRunHistoryRepositoryIds(repositorySelectionOptions.map((option) => option.id));
    setHasInitializedRunHistoryRepositories(true);
  }, [hasInitializedRunHistoryRepositories, repositorySelectionOptions]);

  const automationSourceTextMax = useMemo(() => {
    const trimmed = automationSourceTextMaxDraft.trim();
    if (!trimmed) {
      return { value: null as number | null, valid: false };
    }
    const parsed = Number(trimmed);
    if (!Number.isFinite(parsed) || !Number.isInteger(parsed) || parsed < 1) {
      return { value: null as number | null, valid: false };
    }
    return { value: parsed, valid: true };
  }, [automationSourceTextMaxDraft]);

  const automationSourceTextMaxError =
    automationSourceTextMaxDraft.trim() && !automationSourceTextMax.valid
      ? 'Enter a positive whole number'
      : null;

  const isAutomationDirty = hasUnsavedChanges();
  function hasUnsavedChanges() {
    if (!saved) {
      return false;
    }
    if (
      defaultModeChanged ||
      recommendationsChanged ||
      translateTypeChanged ||
      contextChanged ||
      automationEnabledDraft !== saved.enabled
    ) {
      return true;
    }
    if (
      automationSourceTextMax.valid &&
      automationSourceTextMax.value !== saved.sourceTextMaxCountPerLocale
    ) {
      return true;
    }
    const savedRepositoryMode = getAutomationRepositoryMode(saved);
    const repositoryIdsToSave =
      automationRepositoryModeDraft === 'INCLUDED' ? automationRepositoryIdsDraft : [];
    const excludedRepositoryIdsToSave =
      automationRepositoryModeDraft === 'EXCLUDED' ? automationExcludedRepositoryIdsDraft : [];
    if (automationRepositoryModeDraft !== savedRepositoryMode) {
      return true;
    }
    if (!haveSameSortedIds(repositoryIdsToSave, saved.repositoryIds)) {
      return true;
    }
    if (automationCronExpressionDraft !== (saved.cronExpression ?? '')) {
      return true;
    }
    const savedExcludedLocales = saved.excludedLocaleTagsByRepositoryId ?? {};
    const repositoryIdsWithLocaleRules = new Set([
      ...Object.keys(savedExcludedLocales),
      ...Object.keys(automationExcludedLocalesDraft),
    ]);
    if (
      [...repositoryIdsWithLocaleRules].some(
        (id) =>
          !hasSameSet(automationExcludedLocalesDraft[id] ?? [], savedExcludedLocales[id] ?? []),
      )
    ) {
      return true;
    }
    return !haveSameSortedIds(excludedRepositoryIdsToSave, saved.excludedRepositoryIds);
  }

  const resetSaveAutomation = saveAutomationMutation.reset;
  const resetRunAutomation = runAutomationMutation.reset;
  useEffect(() => {
    if (!isAutomationDirty) {
      return;
    }
    resetSaveAutomation();
    resetRunAutomation();
  }, [isAutomationDirty, resetRunAutomation, resetSaveAutomation]);

  if (!isAdmin) {
    return <Navigate to="/repositories" replace />;
  }

  const handleAutomationRepositoryModeChange = (mode: AutomationRepositoryMode) => {
    edit(
      mode === 'INCLUDED'
        ? { repositoryMode: mode, excludedRepositoryIds: [] }
        : { repositoryMode: mode, repositoryIds: [] },
    );
  };

  const handleSaveAutomationConfig = () => {
    if (!automationSourceTextMax.valid) {
      return;
    }
    saveAutomationMutation.mutate({
      ...(defaultModeChanged && { defaultRecommendationMode: draft.defaultRecommendationMode }),
      ...(recommendationsChanged && { recommendationsEnabled: draft.recommendationsEnabled }),
      ...(translateTypeChanged && { translateType: draft.translateType }),
      ...(contextChanged && { relatedStringsType: draft.relatedStringsType }),
      enabled: automationEnabledDraft,
      repositoryIds:
        automationRepositoryModeDraft === 'INCLUDED' ? automationRepositoryIdsDraft : [],
      excludedRepositoryIds:
        automationRepositoryModeDraft === 'EXCLUDED' ? automationExcludedRepositoryIdsDraft : [],
      excludedLocaleTagsByRepositoryId: automationExcludedLocalesDraft,
      sourceTextMaxCountPerLocale: automationSourceTextMax.value as number,
      cronExpression: automationCronExpressionDraft.trim() || null,
    });
  };

  return (
    <div className="settings-subpage">
      <SettingsSubpageHeader
        backTo="/settings/system"
        backLabel="Back to settings"
        context="Settings"
        title="AI translation automation"
      />
      <div className="settings-page settings-page--wide">
        <details className="settings-card" open>
          <summary className="settings-card__summary">Global translation settings</summary>
          <div className="settings-card">
            {saved?.defaultRecommendationMode && (
              <div className="settings-field">
                <div className="settings-field__label">Default repository mode</div>
                <SingleSelectDropdown
                  label="Default repository mode"
                  options={REPOSITORY_TRANSLATION_MODES}
                  value={defaultMode ?? null}
                  onChange={(next) => next && edit({ defaultRecommendationMode: next })}
                  searchable={false}
                  disabled={automationConfigQuery.isError || saveAutomationMutation.isPending}
                />
                <p className="settings-hint">
                  {
                    REPOSITORY_TRANSLATION_MODES.find((option) => option.value === defaultMode)
                      ?.helper
                  }{' '}
                  Choose a different mode for a repository in{' '}
                  <Link className="settings-table__link" to="/settings/system/repositories">
                    Repository settings
                  </Link>
                  .
                </p>
              </div>
            )}
            <div className="settings-field">
              <div className="settings-field__label">{promptLabel}</div>
              <SingleSelectDropdown
                label={promptLabel}
                options={TARGET_TRANSLATION_MODES}
                value={draft.translateType ?? savedTranslateType}
                onChange={(value) => edit({ translateType: value ?? undefined })}
                searchable={false}
                disabled={
                  !automationConfigQuery.data ||
                  automationConfigQuery.isError ||
                  saveAutomationMutation.isPending
                }
              />
              <div className="settings-hint">
                {translationPromptHelp(draft.translateType ?? savedTranslateType)}
              </div>
            </div>
            <div className="settings-field">
              <div className="settings-field__label">{contextLabel}</div>
              <SingleSelectDropdown
                label={contextLabel}
                options={TRANSLATION_CONTEXT_OPTIONS}
                value={draft.relatedStringsType ?? savedContext}
                onChange={(value) => edit({ relatedStringsType: value ?? undefined })}
                searchable={false}
                disabled={
                  !automationConfigQuery.data ||
                  automationConfigQuery.isError ||
                  saveAutomationMutation.isPending
                }
              />
              <div className="settings-hint">
                An existing repository override takes precedence for related strings.
              </div>
            </div>
            <div className="settings-field">
              <label className="settings-toggle">
                <input
                  type="checkbox"
                  checked={
                    draft.recommendationsEnabled ??
                    automationConfigQuery.data?.recommendationsEnabled ??
                    false
                  }
                  disabled={
                    !automationConfigQuery.data ||
                    automationConfigQuery.isError ||
                    saveAutomationMutation.isPending
                  }
                  onChange={(event) => edit({ recommendationsEnabled: event.target.checked })}
                  aria-describedby="daily-translation-mode-hint"
                />
                <span>Check repository translation modes daily</span>
              </label>
              <p id="daily-translation-mode-hint" className="settings-hint">
                Recheck Auto and Auto with a hint at 03:30 UTC. First-use checks also run when this
                is off.
              </p>
            </div>
          </div>
        </details>
        <section className="settings-card">
          <div className="settings-card__header">
            <h2>Automation</h2>
          </div>
          <p className="settings-note">
            Manual runs use one repository scope mode and apply the per-locale limit immediately.
            Optional cron scheduling is configured below and only targets strings already marked for
            translation, importing them as review-needed.
          </p>
          {automationConfigQuery.error ? (
            <p className="settings-hint is-error">
              {automationConfigQuery.error instanceof Error
                ? automationConfigQuery.error.message
                : 'Failed to load automatic AI translate settings.'}
            </p>
          ) : null}
          <div className="settings-field">
            <label className="settings-toggle">
              <input
                type="checkbox"
                checked={automationEnabledDraft}
                onChange={(event) => edit({ enabled: event.target.checked })}
                disabled={automationConfigQuery.isLoading || saveAutomationMutation.isPending}
              />
              <span>Enable automatic AI translate backlog draining</span>
            </label>
          </div>
          <div className="settings-field">
            <div className="settings-field__header">
              <div className="settings-field__label">Cron schedule</div>
            </div>
            <div className="settings-field__row">
              <input
                type="text"
                className="settings-input"
                value={automationCronExpressionDraft}
                onChange={(event) => edit({ cronExpression: event.target.value })}
                disabled={automationConfigQuery.isLoading || saveAutomationMutation.isPending}
                placeholder="Leave blank to disable cron scheduling"
              />
            </div>
            <div className="settings-pills" role="group" aria-label="Cron schedule presets">
              {CRON_PRESETS.map((preset) => (
                <button
                  key={preset.label}
                  type="button"
                  className={`settings-pill${
                    automationCronExpressionDraft === preset.value ? ' is-active' : ''
                  }`}
                  onClick={() => edit({ cronExpression: preset.value })}
                  disabled={automationConfigQuery.isLoading || saveAutomationMutation.isPending}
                >
                  {preset.label}
                </button>
              ))}
            </div>
            <div className="settings-hint">
              Blank means no scheduled cron run. Manual <code>Run now</code> still works.
            </div>
          </div>
          <div className="settings-field">
            <div className="settings-field__header">
              <div className="settings-field__label">Repository scope</div>
            </div>
            <div className="settings-radio-group">
              <label className="settings-radio-option">
                <input
                  type="radio"
                  name="ai-translate-automation-repository-mode"
                  value="EXCLUDED"
                  checked={automationRepositoryModeDraft === 'EXCLUDED'}
                  onChange={() => handleAutomationRepositoryModeChange('EXCLUDED')}
                  disabled={automationConfigQuery.isLoading || saveAutomationMutation.isPending}
                />
                <span className="settings-radio-option__body">
                  <span className="settings-radio-option__label">
                    All eligible repositories except exclusions
                  </span>
                  <span className="settings-hint">
                    Run every deleted/hidden-safe repository unless it is excluded below.
                  </span>
                </span>
              </label>
              <label className="settings-radio-option">
                <input
                  type="radio"
                  name="ai-translate-automation-repository-mode"
                  value="INCLUDED"
                  checked={automationRepositoryModeDraft === 'INCLUDED'}
                  onChange={() => handleAutomationRepositoryModeChange('INCLUDED')}
                  disabled={automationConfigQuery.isLoading || saveAutomationMutation.isPending}
                />
                <span className="settings-radio-option__body">
                  <span className="settings-radio-option__label">Only selected repositories</span>
                  <span className="settings-hint">
                    Run only repositories selected in the include list below.
                  </span>
                </span>
              </label>
            </div>
          </div>
          {automationRepositoryModeDraft === 'INCLUDED' ? (
            <RepositoryMultiSelect
              label="Included repositories"
              options={repositorySelectionOptions}
              selectedIds={automationRepositoryIdsDraft}
              onChange={(next) => edit({ repositoryIds: [...next].sort((a, b) => a - b) })}
              className="settings-repository-select"
              buttonAriaLabel="Choose repositories for automatic AI translate"
              disabled={automationConfigQuery.isLoading || saveAutomationMutation.isPending}
            />
          ) : (
            <RepositoryMultiSelect
              label="Excluded repositories"
              options={repositorySelectionOptions}
              selectedIds={automationExcludedRepositoryIdsDraft}
              onChange={(next) => edit({ excludedRepositoryIds: [...next].sort((a, b) => a - b) })}
              className="settings-repository-select"
              buttonAriaLabel="Exclude repositories from automatic AI translate"
              disabled={automationConfigQuery.isLoading || saveAutomationMutation.isPending}
            />
          )}
          <div className="settings-field">
            <div className="settings-field__header">
              <div className="settings-field__label">Per-locale batch size</div>
            </div>
            <div className="settings-field__row">
              <input
                type="number"
                min={1}
                inputMode="numeric"
                className="settings-input"
                value={automationSourceTextMaxDraft}
                onChange={(event) => edit({ sourceTextMaxCountPerLocale: event.target.value })}
                disabled={automationConfigQuery.isLoading || saveAutomationMutation.isPending}
              />
            </div>
            {automationSourceTextMaxError ? (
              <div className="settings-hint is-error">{automationSourceTextMaxError}</div>
            ) : (
              <div className="settings-hint">
                Limits how many source strings per locale each automation sweep schedules.
              </div>
            )}
          </div>
          <AiTranslateRepositoryLocalesField
            repositories={repositories ?? []}
            eligibleRepositoryIds={(repositories ?? [])
              .filter((repository) =>
                automationRepositoryModeDraft === 'INCLUDED'
                  ? automationRepositoryIdsDraft.includes(repository.id)
                  : !automationExcludedRepositoryIdsDraft.includes(repository.id),
              )
              .map((repository) => repository.id)}
            excludedLocaleTagsByRepositoryId={automationExcludedLocalesDraft}
            onChange={(excludedLocaleTagsByRepositoryId) =>
              edit({ excludedLocaleTagsByRepositoryId })
            }
            disabled={
              !automationConfigQuery.data ||
              automationConfigQuery.isError ||
              saveAutomationMutation.isPending
            }
          />
          <div className="settings-card__footer">
            <div className="settings-card__footer-group">
              <div className="settings-actions">
                <button
                  type="button"
                  className="settings-button"
                  onClick={() => runAutomationMutation.mutate()}
                  disabled={
                    automationConfigQuery.isLoading ||
                    saveAutomationMutation.isPending ||
                    runAutomationMutation.isPending
                  }
                >
                  Run now
                </button>
                <button
                  type="button"
                  className="settings-button settings-button--primary"
                  onClick={handleSaveAutomationConfig}
                  disabled={
                    automationConfigQuery.isLoading ||
                    saveAutomationMutation.isPending ||
                    runAutomationMutation.isPending ||
                    !automationSourceTextMax.valid ||
                    !isAutomationDirty
                  }
                >
                  Save
                </button>
              </div>
              {runAutomationMutation.error ? (
                <p className="settings-hint is-error">
                  {runAutomationMutation.error instanceof Error
                    ? runAutomationMutation.error.message
                    : 'Failed to run automatic AI translate.'}
                </p>
              ) : null}
              {saveAutomationMutation.error ? (
                <p className="settings-hint is-error">
                  {saveAutomationMutation.error instanceof Error
                    ? saveAutomationMutation.error.message
                    : 'Failed to save automatic AI translate settings.'}
                </p>
              ) : null}
              {runAutomationMutation.data ? (
                <p className="settings-hint">
                  Scheduled {runAutomationMutation.data.scheduledRepositoryCount}{' '}
                  {runAutomationMutation.data.scheduledRepositoryCount === 1
                    ? 'repository'
                    : 'repositories'}
                  .
                </p>
              ) : null}
              {saveAutomationMutation.isSuccess && !isAutomationDirty ? (
                <p className="settings-hint">Settings saved.</p>
              ) : null}
            </div>
          </div>
        </section>

        <section className="settings-card" aria-labelledby="settings-ai-translate-runs">
          <div className="settings-card__header">
            <h2 id="settings-ai-translate-runs">Recent runs</h2>
          </div>
          {automationRunsQuery.error ? (
            <p className="settings-hint is-error">
              {automationRunsQuery.error instanceof Error
                ? automationRunsQuery.error.message
                : 'Failed to load recent AI translate runs.'}
            </p>
          ) : null}
          <div className="settings-hint">
            Repository-level AI translate jobs scheduled by automation or manual runs.
          </div>
          <div className="settings-filter-grid">
            <div className="settings-field">
              <RepositoryMultiSelect
                label="Repositories"
                options={repositorySelectionOptions}
                selectedIds={runHistoryRepositoryIds}
                onChange={(next) => setRunHistoryRepositoryIds([...next].sort((a, b) => a - b))}
                className="settings-repository-select"
                buttonAriaLabel="Filter recent AI translate runs by repository"
                disabled={automationRunsQuery.isLoading}
              />
            </div>
            <div className="settings-field">
              <NumericPresetDropdown
                value={runHistoryLimit}
                buttonLabel={`${runHistoryLimit} rows`}
                menuLabel="Recent run row count"
                presetOptions={RECENT_RUN_LIMIT_PRESETS.map((size) => ({
                  value: size,
                  label: String(size),
                }))}
                onChange={setRunHistoryLimit}
                disabled={automationRunsQuery.isLoading}
                ariaLabel="Recent run row count"
                pillsClassName="settings-pills"
                optionClassName="settings-pill"
                optionActiveClassName="is-active"
                customActiveClassName="is-active"
                customButtonClassName="settings-pill"
                customInitialValue={CUSTOM_RECENT_RUN_LIMIT_INITIAL_VALUE}
              />
            </div>
          </div>
          <div className="settings-table-wrapper">
            <table className="settings-table">
              <thead>
                <tr>
                  <th>Created</th>
                  <th>Source</th>
                  <th>Repository</th>
                  <th>Status</th>
                  <th>Pollable task</th>
                  <th>Model</th>
                  <th>Batch</th>
                  <th>Tokens</th>
                  <th>Est. cost</th>
                  <th>Lineage</th>
                </tr>
              </thead>
              <tbody>
                {automationRunsQuery.data?.length ? (
                  automationRunsQuery.data.map((run) => {
                    const isExpanded = expandedRunId === run.id;
                    return (
                      <Fragment key={run.id}>
                        <tr>
                          <td>{formatDateTime(run.createdAt)}</td>
                          <td>{run.triggerSource.toLowerCase()}</td>
                          <td>{run.repositoryName}</td>
                          <td>{formatStatus(run.status)}</td>
                          <td>{run.pollableTaskId ?? '—'}</td>
                          <td>{run.model}</td>
                          <td>{run.sourceTextMaxCountPerLocale}</td>
                          <td>{formatTotalTokens(run)}</td>
                          <td>{formatEstimatedCostUsd(run.estimatedCostUsd)}</td>
                          <td>
                            <button
                              type="button"
                              className="settings-table-button"
                              onClick={() => setExpandedRunId(isExpanded ? null : run.id)}
                              disabled={run.pollableTaskId == null}
                              aria-expanded={isExpanded}
                            >
                              {isExpanded ? 'Hide' : 'Show'}
                            </button>
                          </td>
                        </tr>
                        {isExpanded ? (
                          <tr className="settings-table__expanded-row">
                            <td colSpan={10}>
                              <RunLineageDrilldown
                                attempts={lineageAttemptsQuery.data ?? []}
                                isLoading={lineageAttemptsQuery.isLoading}
                                errorMessage={
                                  lineageAttemptsQuery.error instanceof Error
                                    ? lineageAttemptsQuery.error.message
                                    : lineageAttemptsQuery.error
                                      ? 'Failed to load AI translate lineage.'
                                      : null
                                }
                              />
                            </td>
                          </tr>
                        ) : null}
                      </Fragment>
                    );
                  })
                ) : (
                  <tr>
                    <td colSpan={10}>
                      {runHistoryRepositoryIds.length === 0
                        ? 'No repositories selected.'
                        : automationRunsQuery.isLoading
                          ? 'Loading runs…'
                          : 'No runs recorded yet.'}
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>
        </section>
      </div>
    </div>
  );
}

function RunLineageDrilldown({
  attempts,
  isLoading,
  errorMessage,
}: {
  attempts: ApiAiTranslateLineageAttempt[];
  isLoading: boolean;
  errorMessage: string | null;
}) {
  const [jsonPayload, setJsonPayload] = useState<{
    items: JsonPayloadModalItem[];
    activeItemKey: string;
  } | null>(null);

  if (errorMessage) {
    return <div className="settings-hint is-error">{errorMessage}</div>;
  }

  if (isLoading) {
    return <div className="settings-hint">Loading lineage…</div>;
  }

  if (!attempts.length) {
    return <div className="settings-hint">No lineage recorded for this run.</div>;
  }

  return (
    <>
      <div className="settings-table-wrapper settings-table-wrapper--nested">
        <table className="settings-table settings-table--nested">
          <thead>
            <tr>
              <th>Created</th>
              <th>Locale</th>
              <th>Text unit</th>
              <th>Variant</th>
              <th>Status</th>
              <th>Model</th>
              <th>Group</th>
              <th>JSON</th>
            </tr>
          </thead>
          <tbody>
            {attempts.map((attempt) => {
              const jsonItems = getRunLineageJsonItems(attempt);
              return (
                <tr key={attempt.id}>
                  <td>{formatDateTime(attempt.createdDate)}</td>
                  <td>{attempt.localeBcp47Tag}</td>
                  <td>
                    <Link to={getTextUnitLink(attempt)}>{formatTextUnitLabel(attempt)}</Link>
                  </td>
                  <td>{attempt.tmTextUnitVariantId ?? '—'}</td>
                  <td>{formatStatus(attempt.status ?? 'UNKNOWN')}</td>
                  <td>{attempt.model ?? '—'}</td>
                  <td>{attempt.requestGroupId ?? '—'}</td>
                  <td>
                    <div className="settings-inline-links">
                      {jsonItems.map((item) => (
                        <button
                          key={item.key}
                          type="button"
                          className="settings-table-button"
                          onClick={() =>
                            setJsonPayload({ items: jsonItems, activeItemKey: item.key })
                          }
                        >
                          {item.label}
                        </button>
                      ))}
                    </div>
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
      <JsonPayloadModal
        open={Boolean(jsonPayload)}
        items={jsonPayload?.items ?? []}
        activeItemKey={jsonPayload?.activeItemKey ?? null}
        onActiveItemKeyChange={(activeItemKey) =>
          setJsonPayload((current) => (current ? { ...current, activeItemKey } : current))
        }
        onClose={() => setJsonPayload(null)}
      />
    </>
  );
}

function getRunLineageJsonItems(attempt: ApiAiTranslateLineageAttempt): JsonPayloadModalItem[] {
  const items: JsonPayloadModalItem[] = [
    {
      key: 'details',
      label: 'Details',
      title: 'AI Translate details JSON',
      url: buildAiTranslateAttemptDetailsUrl(
        attempt.tmTextUnitId,
        attempt.id,
        attempt.localeBcp47Tag,
      ),
    },
  ];
  if (attempt.hasRequestPayload) {
    items.push({
      key: 'request',
      label: 'Request',
      title: 'AI Translate request JSON',
      url: buildAiTranslateAttemptPayloadUrl(
        attempt.tmTextUnitId,
        attempt.id,
        attempt.localeBcp47Tag,
        'request',
      ),
    });
  }
  if (attempt.hasResponsePayload) {
    items.push({
      key: 'response',
      label: 'Response',
      title: 'AI Translate response JSON',
      url: buildAiTranslateAttemptPayloadUrl(
        attempt.tmTextUnitId,
        attempt.id,
        attempt.localeBcp47Tag,
        'response',
      ),
    });
  }
  return items;
}

function formatDateTime(value: string | null) {
  if (!value) {
    return '—';
  }
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) {
    return value;
  }
  return date.toLocaleString();
}

function formatStatus(value: string) {
  return value.toLowerCase().split('_').join(' ');
}

function getAutomationRepositoryMode(
  config: ApiAiTranslateAutomationConfig,
): AutomationRepositoryMode {
  return config.repositoryIds.length > 0 ? 'INCLUDED' : 'EXCLUDED';
}

function haveSameSortedIds(left: number[], right: number[]) {
  if (left.length !== right.length) {
    return false;
  }
  return left.every((value, index) => value === right[index]);
}

function getTextUnitLink(attempt: ApiAiTranslateLineageAttempt) {
  return `/text-units/${attempt.tmTextUnitId}?locale=${encodeURIComponent(attempt.localeBcp47Tag)}`;
}

function formatTextUnitLabel(attempt: ApiAiTranslateLineageAttempt) {
  const name = attempt.tmTextUnitName?.trim();
  return name ? name : `#${attempt.tmTextUnitId}`;
}

function formatTotalTokens(run: ApiAiTranslateAutomationRun) {
  return run.inputTokens + run.outputTokens;
}

function formatEstimatedCostUsd(value: string | null) {
  if (value == null) {
    return '—';
  }
  const parsed = Number(value);
  if (!Number.isFinite(parsed) || parsed <= 0) {
    return '—';
  }
  return `$${parsed.toFixed(6)}`;
}
