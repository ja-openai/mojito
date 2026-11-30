import './source-change-bundle.css';

import { useQuery } from '@tanstack/react-query';
import { type KeyboardEvent, useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';

import { fetchLocales } from '../../api/locales';
import type { ApiRepository } from '../../api/repositories';
import {
  saveSourceChangeBundle,
  type SourceChangeExistingTranslationPolicy,
  type SourceChangeImport,
} from '../../api/source-change-bundles';
import type { TextUnitSearchRequest } from '../../api/text-units';
import { ConfirmModal } from '../../components/ConfirmModal';
import { LocaleMultiSelect } from '../../components/LocaleMultiSelect';
import { Modal } from '../../components/Modal';
import { useLocaleDisplayNameResolver } from '../../utils/localeDisplayNames';
import { useWorkbenchCollections } from '../workbench/useWorkbenchCollections';
import { downloadBlob } from '../workbench/workbench-import-export';
import type { WorkbenchCollectionEntry } from '../workbench/workbench-types';
import {
  previewSourceChangeSearch,
  type SourceChangeBatchPreview,
  type SourceChangeBatchProgress,
  sourceChangeChunks,
  type SourceChangeItemResult,
  type SourceChangePreparedBatch,
  type SourceChangeTargetMode,
  type SourceChangeTargetStatus,
  validateSourceChangeResult,
} from './source-change-batch';
import { SourceChangeBatchSource } from './SourceChangeBatchSource';

type BatchExecution = {
  importId: string;
  requests: SourceChangeImport[];
  itemIds: string[];
  openReview: boolean;
};
const PAGE_SIZE = 25;
type PreviewFilter = 'all' | 'ready' | 'blocked' | 'applied';
const targetStatusLabels = {
  KEEP: 'Keep original status',
  NEEDS_REVIEW: 'Needs review',
  ACCEPTED: 'Accepted',
  AI: 'Let AI decide',
};
const successful = (item: SourceChangeItemResult | undefined) =>
  item?.status === 'APPLIED' || item?.status === 'REPLAYED';

export function SourceChangeBatchDialog({
  search,
  repositories = [],
  onClose,
}: {
  search: TextUnitSearchRequest;
  repositories?: Pick<ApiRepository, 'id' | 'name'>[];
  onClose: () => void;
}) {
  const [frozenSearch] = useState(() => structuredClone(search));
  const [find, setFind] = useState("'");
  const [replacement, setReplacement] = useState('’');
  const [targetMode, setTargetMode] = useState<SourceChangeTargetMode>('keep');
  const [targetLocales, setTargetLocales] = useState<string[]>([]);
  const [targetStatus, setTargetStatus] = useState<SourceChangeTargetStatus>('KEEP');
  const [existingTranslationPolicy, setExistingTranslationPolicy] =
    useState<SourceChangeExistingTranslationPolicy>('KEEP_EXISTING');
  const [aiInstructions, setAiInstructions] = useState('');
  const [openReview, setOpenReview] = useState(false);
  const navigate = useNavigate();
  const { createCollection } = useWorkbenchCollections();
  const reviewCollectionId = useRef<string | null>(null);
  const [preview, setPreview] = useState<SourceChangeBatchPreview | null>(null);
  const preparedBatch = useRef<{ key: string; batch: SourceChangePreparedBatch } | null>(null);
  const [excludeBlocked, setExcludeBlocked] = useState(false);
  const [execution, setExecution] = useState<BatchExecution | null>(null);
  const [results, setResults] = useState<Record<string, SourceChangeItemResult>>({});
  const [reviewOpened, setReviewOpened] = useState(false);
  const [progress, setProgress] = useState<SourceChangeBatchProgress | null>(null);
  const [busy, setBusy] = useState<'preview' | 'apply' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [page, setPage] = useState(0);
  const [filter, setFilter] = useState<PreviewFilter>('all');
  const resultsRef = useRef<HTMLDivElement>(null);
  const [showClose, setShowClose] = useState(false);
  const mounted = useRef(true);
  const rootRef = useRef<HTMLDivElement>(null);
  const pause = useRef(false);
  const previewAbort = useRef<AbortController | null>(null);
  const localeName = useLocaleDisplayNameResolver();
  const locales = useQuery({
    queryKey: ['locales'],
    queryFn: fetchLocales,
    enabled: targetMode !== 'keep',
    staleTime: 30_000,
  });
  const localeOptions = Array.from(new Set(locales.data?.map((locale) => locale.bcp47Tag)))
    .map((tag) => ({ tag, label: localeName(tag) }))
    .sort((left, right) => left.label.localeCompare(right.label));

  useEffect(() => {
    mounted.current = true;
    const previousFocus = document.activeElement;
    rootRef.current?.focus();
    return () => {
      mounted.current = false;
      previewAbort.current?.abort();
      if (previousFocus instanceof HTMLElement) previousFocus.focus();
    };
  }, []);
  useEffect(() => {
    rootRef.current?.focus();
  }, [preview]);
  const previewById = new Map(preview?.results.map((item) => [item.itemId, item]));
  const ready =
    preview?.strings.filter(
      (item) =>
        previewById.get(item.itemId)?.status === 'PREVIEWED' &&
        !previewById.get(item.itemId)?.error &&
        Boolean(item.destinationFingerprint),
    ) ?? [];
  const blocked = (preview?.strings.length ?? 0) - ready.length;
  const savedCount = Object.values(results).filter(successful).length;
  const allSaved = Boolean(execution && savedCount === execution.itemIds.length);
  const finished = allSaved && (!execution?.openReview || reviewOpened);
  const locked = Boolean(busy || execution);
  const invalidTargets =
    targetMode !== 'keep' && (targetLocales.length === 0 || locales.isPending || locales.isError);
  const currentStep = execution ? 2 : preview || busy === 'preview' ? 1 : 0;
  const skippedLocales = ready.reduce(
    (count, item) => count + item.translations.filter((entry) => entry.decision === 'SKIP').length,
    0,
  );
  const keepLocales = ready.reduce(
    (count, item) => count + item.translations.filter((entry) => entry.decision === 'REUSE').length,
    0,
  );
  const adaptedLocales = ready.reduce(
    (count, item) =>
      count + item.translations.filter((entry) => entry.decision === 'REPLACE').length,
    0,
  );
  const translationResults = ready.flatMap(
    (item) => (results[item.itemId] ?? previewById.get(item.itemId))?.translations ?? [],
  );
  const hasOutcomes =
    translationResults.length > 0 && translationResults.every((entry) => entry.outcome);
  const rejectedLocales = ready.reduce(
    (count, item) =>
      count +
      ((results[item.itemId] ?? previewById.get(item.itemId))?.translations.filter(
        (entry) => entry.action !== 'SKIP' && entry.includedInLocalizedFile === false,
      ).length ?? 0),
    0,
  );
  const statusOf = (itemId: string): PreviewFilter => {
    const result = results[itemId] ?? previewById.get(itemId);
    if (successful(result)) return 'applied';
    if (result?.error || result?.status === 'INVALID' || result?.status === 'CONFLICT')
      return 'blocked';
    return 'ready';
  };
  const filterCounts = { all: preview?.strings.length ?? 0, ready: 0, blocked: 0, applied: 0 };
  preview?.strings.forEach((item) => filterCounts[statusOf(item.itemId)]++);
  const filteredStrings =
    preview?.strings.filter((item) => filter === 'all' || statusOf(item.itemId) === filter) ?? [];
  const currentPage = Math.min(
    page,
    Math.max(0, Math.ceil(filteredStrings.length / PAGE_SIZE) - 1),
  );
  const visibleStrings = filteredStrings.slice(
    currentPage * PAGE_SIZE,
    (currentPage + 1) * PAGE_SIZE,
  );
  useEffect(() => {
    if (resultsRef.current) resultsRef.current.scrollTop = 0;
  }, [page, filter]);

  useEffect(() => {
    if ((!preview && !busy) || finished) return;
    const warn = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [preview, busy, finished]);

  const invalidate = () => {
    setPreview(null);
    setExcludeBlocked(false);
    setProgress(null);
    setError(null);
    setPage(0);
    setFilter('all');
  };
  const requestClose = () => {
    if (busy === 'apply') return;
    if ((preview || execution) && !finished) setShowClose(true);
    else onClose();
  };
  const prepare = async () => {
    if (locked || !find || find === replacement || invalidTargets) return;
    invalidate();
    setBusy('preview');
    const controller = new AbortController();
    previewAbort.current = controller;
    const key = JSON.stringify([find, replacement, targetMode, targetLocales, aiInstructions]);
    const prepared =
      preparedBatch.current?.key === key && !preparedBatch.current.batch.preparationFailures?.length
        ? preparedBatch.current.batch
        : undefined;
    setProgress({
      phase: prepared ? 'Preparing source previews' : 'Scanning all matching sources',
      completed: 0,
    });
    try {
      const next = await previewSourceChangeSearch({
        search: frozenSearch,
        find,
        replacement,
        targetMode,
        targetLocales,
        targetStatus,
        existingTranslationPolicy,
        aiInstructions: targetMode === 'ai' ? aiInstructions : undefined,
        prepared,
        onPrepared: (batch) => {
          if (mounted.current) preparedBatch.current = { key, batch };
        },
        signal: controller.signal,
        onProgress: (value) => {
          if (mounted.current) setProgress(value);
        },
        isCancelled: () => !mounted.current,
      });
      if (mounted.current) {
        setPreview(next);
        setProgress(null);
      }
    } catch (cause) {
      if (mounted.current) {
        setError(errorMessage(cause));
        setProgress(null);
      }
    } finally {
      if (previewAbort.current === controller) previewAbort.current = null;
      if (mounted.current) setBusy(null);
    }
  };
  const makeExecution = (): BatchExecution | null =>
    preview && ready.length
      ? {
          importId: preview.importId,
          requests: sourceChangeChunks(preview.importId, ready, false),
          itemIds: ready.map((item) => item.itemId),
          openReview,
        }
      : null;
  const openReviewSetup = async (
    fixed: BatchExecution,
    sourceResults: Record<string, SourceChangeItemResult>,
  ) => {
    const entries = new Map<number, WorkbenchCollectionEntry>();
    for (const source of fixed.requests.flatMap((request) => request.strings)) {
      const result = sourceResults[source.itemId];
      if (!successful(result) || !result.newTmTextUnitId) {
        throw new Error('A prepared source ID is missing. Download the receipt before retrying.');
      }
      const repository = repositories.find((entry) => entry.name === source.repositoryName);
      if (!repository) {
        throw new Error(
          'Could not identify a prepared source repository. Download the receipt before retrying.',
        );
      }
      entries.set(result.newTmTextUnitId, {
        tmTextUnitId: result.newTmTextUnitId,
        repositoryId: repository.id,
      });
    }
    if (!reviewCollectionId.current) {
      reviewCollectionId.current = createCollection('Source changes', Array.from(entries.values()));
      if (!reviewCollectionId.current)
        throw new Error('Could not create the source changes collection.');
    }
    await navigate('/review-projects/new', {
      state: {
        collectionId: reviewCollectionId.current,
        collectionName: 'Source changes',
        repositoryIds: Array.from(
          new Set(Array.from(entries.values(), (entry) => entry.repositoryId)),
        ),
        tmTextUnitIds: Array.from(entries.keys()),
        sourceMode: 'TEXT_UNITS',
        statusFilter: 'ALL',
        defaultName: 'Review · Source changes',
      },
    });
    if (mounted.current) setReviewOpened(true);
    onClose();
  };
  const apply = async () => {
    if (busy || (!execution && blocked > 0 && !excludeBlocked)) return;
    const fixed = execution ?? makeExecution();
    if (!fixed) return;
    setExecution(fixed);
    setBusy('apply');
    setError(null);
    pause.current = false;
    const nextResults = { ...results };
    try {
      for (const request of fixed.requests) {
        if (request.strings.every((item) => successful(nextResults[item.itemId]))) continue;
        if (pause.current || !mounted.current) return;
        setProgress({
          phase: 'Preparing sources',
          completed: Object.values(nextResults).filter(successful).length,
          total: fixed.itemIds.length,
        });
        const response = await saveSourceChangeBundle(request);
        validateSourceChangeResult(request, response);
        response.strings.forEach((item) => {
          nextResults[item.itemId] = item;
        });
        if (!mounted.current) return;
        setResults({ ...nextResults });
      }
      if (fixed.itemIds.every((id) => successful(nextResults[id]))) {
        if (fixed.openReview && !pause.current && mounted.current) {
          await openReviewSetup(fixed, nextResults);
        }
        if (mounted.current)
          setProgress({
            phase: 'Sources prepared',
            completed: fixed.itemIds.length,
            total: fixed.itemIds.length,
          });
      } else if (mounted.current) {
        setProgress({
          phase: 'Some sources need attention',
          completed: Object.values(nextResults).filter(successful).length,
          total: fixed.itemIds.length,
        });
      }
    } catch (cause) {
      if (mounted.current) setError(errorMessage(cause));
    } finally {
      if (mounted.current) setBusy(null);
    }
  };
  const download = (receipt: boolean) => {
    const fixed = execution ?? makeExecution();
    if (!fixed) return;
    const data = receipt
      ? {
          importId: fixed.importId,
          itemIds: fixed.itemIds,
          sources: Object.values(results),
          reviewCollectionId: reviewCollectionId.current,
        }
      : {
          format: 'source-change-batch-v1',
          search: frozenSearch,
          find,
          replacement,
          targetMode,
          targetStatus,
          targetLocales: targetMode === 'keep' ? [] : targetLocales,
          aiInstructions: targetMode === 'ai' ? aiInstructions : undefined,
          importId: fixed.importId,
          bundles: fixed.requests,
          itemIds: fixed.itemIds,
          reviewProject: null,
          scannedSources: preview?.scannedSources ?? 0,
          unchangedSources: preview?.unchangedSources ?? 0,
          changedSources: fixed.itemIds.length,
          excludedSources: blocked,
        };
    downloadBlob(
      new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' }),
      `source-change-${receipt ? 'receipt' : 'batch'}-${fixed.importId}.json`,
    );
  };
  const handleKeys = (event: KeyboardEvent<HTMLDivElement>) => {
    if (showClose) return;
    if (event.key === 'Escape') {
      event.preventDefault();
      event.stopPropagation();
      requestClose();
    }
    if (event.key !== 'Tab') return;
    const controls = rootRef.current?.querySelectorAll<HTMLElement>(
      'button:not(:disabled),input:not(:disabled),select:not(:disabled),textarea:not(:disabled),a[href],summary',
    );
    if (!controls?.length) return;
    const first = controls[0];
    const last = controls[controls.length - 1];
    if (
      event.shiftKey &&
      (document.activeElement === first || document.activeElement === rootRef.current)
    ) {
      event.preventDefault();
      last.focus();
    } else if (!event.shiftKey && document.activeElement === last) {
      event.preventDefault();
      first.focus();
    }
  };

  return (
    <>
      <Modal
        open
        size="xl"
        ariaLabel="Prepare source changes"
        className={`source-change-bundle source-change-batch${preview ? ' source-change-batch--preview' : ''}`}
      >
        <div
          className="source-change-batch__frame"
          ref={rootRef}
          tabIndex={-1}
          onKeyDown={handleKeys}
          aria-busy={Boolean(busy)}
        >
          <header className="source-change-batch__header">
            <div className="modal__header">
              <h2 className="modal__title">
                {execution
                  ? finished
                    ? 'Source changes prepared'
                    : busy === 'apply'
                      ? 'Applying source changes'
                      : 'Source change results'
                  : preview
                    ? 'Review source changes'
                    : 'Prepare source changes'}
              </h2>
              <button className="modal__button" disabled={busy === 'apply'} onClick={requestClose}>
                Close
              </button>
            </div>
            <ol className="source-change-batch__steps" aria-label="Source change workflow">
              {['Configure', 'Review', 'Apply'].map((label, index) => (
                <li
                  key={label}
                  aria-current={currentStep === index ? 'step' : undefined}
                  data-completed={currentStep > index}
                >
                  <span className="source-change-batch__step-number" aria-hidden="true">
                    {index + 1}
                  </span>
                  {label}
                </li>
              ))}
            </ol>
            {!preview && !execution && (
              <p className="source-change-bundle__hint source-change-batch__workflow-hint">
                Preview builds the proposed sources and translations, checks translation integrity,
                and shows the resulting statuses. Nothing is saved until Apply.
              </p>
            )}
            {preview && (
              <>
                <div className="source-change-batch__setup-summary">
                  <p tabIndex={0} aria-label="Replacement and review settings">
                    Replace <code>{find}</code> with <code>{replacement || '(empty)'}</code> in all
                    matching sources ·{' '}
                    {targetMode === 'keep'
                      ? 'Keep translations unchanged'
                      : `${targetMode === 'ai' ? 'AI adaptation' : 'Same target replacement'}: ${targetLocales.join(', ')}`}{' '}
                    · Status: {targetStatusLabels[targetStatus]} ·{' '}
                    {existingTranslationPolicy === 'OVERWRITE'
                      ? 'Overwrite existing translations'
                      : 'Keep existing translations'}{' '}
                    · {openReview ? 'Open review setup after applying' : 'No review project'}
                  </p>
                  <button className="modal__button" disabled={locked} onClick={invalidate}>
                    Edit setup
                  </button>
                </div>
                <section
                  className="source-change-batch__summary"
                  aria-label="Batch preview summary"
                >
                  <h3>{preview.scannedSources} distinct sources matched the search</h3>
                  <p>
                    {ready.length} ready · {blocked} blocked · {preview.unchangedSources} unchanged
                  </p>
                  <p className="source-change-bundle__hint">
                    {hasOutcomes ? (
                      <>
                        {translationResults.filter((entry) => entry.outcome === 'KEPT').length} kept
                        · {translationResults.filter((entry) => entry.outcome === 'ADDED').length}{' '}
                        added ·{' '}
                        {translationResults.filter((entry) => entry.outcome === 'REPLACED').length}{' '}
                        replaced ·{' '}
                        {translationResults.filter((entry) => entry.outcome === 'SKIPPED').length}{' '}
                        skipped
                      </>
                    ) : (
                      <>
                        {keepLocales} translations to keep · {adaptedLocales} to adapt ·{' '}
                        {skippedLocales} locale translations skipped
                      </>
                    )}{' '}
                    · {rejectedLocales} rejected
                  </p>
                  {rejectedLocales > 0 && (
                    <p className="source-change-bundle__hint">
                      Rejected translations are excluded from output. Their source changes can still
                      be applied.
                    </p>
                  )}
                </section>
                <div className="source-change-batch__result-controls">
                  <div
                    className="source-change-batch__filters"
                    role="group"
                    aria-label="Filter source previews"
                  >
                    {(
                      [
                        'all',
                        'ready',
                        'blocked',
                        ...(execution ? ['applied'] : []),
                      ] as PreviewFilter[]
                    ).map((value) => (
                      <button
                        key={value}
                        className="modal__button"
                        aria-pressed={filter === value}
                        onClick={() => {
                          setFilter(value);
                          setPage(0);
                        }}
                      >
                        {value.charAt(0).toUpperCase() + value.slice(1)} ({filterCounts[value]})
                      </button>
                    ))}
                  </div>
                  <nav
                    className="source-change-batch__pagination"
                    aria-label="Source preview pages"
                  >
                    <span>
                      {filteredStrings.length
                        ? `Showing ${currentPage * PAGE_SIZE + 1}–${Math.min((currentPage + 1) * PAGE_SIZE, filteredStrings.length)} of ${filteredStrings.length} changed sources`
                        : 'No sources in this view'}
                    </span>
                    <button
                      className="modal__button"
                      disabled={currentPage === 0}
                      onClick={() => setPage(currentPage - 1)}
                    >
                      Previous sources
                    </button>
                    <button
                      className="modal__button"
                      disabled={(currentPage + 1) * PAGE_SIZE >= filteredStrings.length}
                      onClick={() => setPage(currentPage + 1)}
                    >
                      Next sources
                    </button>
                  </nav>
                </div>
              </>
            )}
          </header>
          {!preview && (
            <div className="source-change-batch__setup">
              <p className="modal__body">
                Use all sources matching the current Workbench search, across all pages. Each source
                is included once, with all its configured target locales. The displayed Workbench
                result limit does not limit this batch.
              </p>
              <div className="source-change-bundle__sources source-change-batch__transform">
                <label>
                  Find in source
                  <input
                    aria-label="Find in source"
                    value={find}
                    disabled={locked}
                    onChange={(event) => {
                      setFind(event.target.value);
                      invalidate();
                    }}
                  />
                </label>
                <label>
                  Replace with
                  <input
                    aria-label="Replace with"
                    value={replacement}
                    disabled={locked}
                    onChange={(event) => {
                      setReplacement(event.target.value);
                      invalidate();
                    }}
                  />
                </label>
              </div>
              <p className="source-change-bundle__hint">
                Literal, case-sensitive replacement of every occurrence.
              </p>
              <section
                className="source-change-bundle__section source-change-batch__target-options"
                aria-label="Target translation changes"
              >
                <label>
                  Target translations
                  <select
                    aria-label="Target translations"
                    value={targetMode}
                    disabled={locked}
                    onChange={(event) => {
                      const next = event.target.value as SourceChangeTargetMode;
                      setTargetMode(next);
                      setTargetStatus(next === 'keep' ? 'KEEP' : 'NEEDS_REVIEW');
                      invalidate();
                    }}
                  >
                    <option value="keep">Keep unchanged</option>
                    <option value="replace">Apply same replacement</option>
                    <option value="ai">Adapt with AI</option>
                  </select>
                </label>
                {targetMode === 'keep' ? (
                  <p className="source-change-bundle__hint">
                    Existing translation text is kept unchanged.
                  </p>
                ) : (
                  <>
                    <LocaleMultiSelect
                      label="Target locales"
                      buttonAriaLabel="Choose target locales"
                      options={localeOptions}
                      selectedTags={targetLocales}
                      onChange={(next) => {
                        setTargetLocales(next);
                        invalidate();
                      }}
                      disabled={locked || locales.isPending || locales.isError}
                      showSelectionPresets
                    />
                    {locales.isPending && <p role="status">Loading target locales…</p>}
                    {locales.isError && (
                      <p className="source-change-bundle__error" role="alert">
                        Could not load target locales: {errorMessage(locales.error)}
                      </p>
                    )}
                    {!targetLocales.length && (
                      <p className="source-change-bundle__hint">
                        Choose at least one target locale before previewing.
                      </p>
                    )}
                    <p className="source-change-bundle__hint">
                      {targetMode === 'replace'
                        ? 'Apply the same literal replacement to existing translations in these locales.'
                        : 'AI proposes changes using the old source, new source, and existing translation for each locale.'}{' '}
                      Other locales are kept unchanged.
                    </p>
                    {targetMode === 'ai' && (
                      <label>
                        AI adaptation instructions (optional)
                        <textarea
                          aria-label="AI adaptation instructions"
                          value={aiInstructions}
                          maxLength={2000}
                          rows={3}
                          placeholder="For example: Keep the new product name untranslated."
                          disabled={locked}
                          onChange={(event) => {
                            setAiInstructions(event.target.value);
                            invalidate();
                          }}
                        />
                      </label>
                    )}
                  </>
                )}
                <label>
                  When a translation already exists
                  <select
                    aria-label="When a translation already exists"
                    value={existingTranslationPolicy}
                    disabled={locked}
                    onChange={(event) => {
                      setExistingTranslationPolicy(
                        event.target.value as SourceChangeExistingTranslationPolicy,
                      );
                      invalidate();
                    }}
                  >
                    <option value="KEEP_EXISTING">Keep existing</option>
                    <option value="OVERWRITE">Overwrite with prepared translation</option>
                  </select>
                </label>
                <p className="source-change-bundle__hint">
                  {existingTranslationPolicy === 'OVERWRITE'
                    ? 'Overwrite changes existing translations, including those already in use when the replacement source is active.'
                    : 'Keep translations already saved for the replacement source, including their status and update policy.'}
                </p>
                <label>
                  Status for prepared translations
                  <select
                    aria-label="Status for prepared translations"
                    value={targetStatus}
                    disabled={locked}
                    onChange={(event) => {
                      setTargetStatus(event.target.value as SourceChangeTargetStatus);
                      invalidate();
                    }}
                  >
                    {Object.entries(targetStatusLabels)
                      .filter(([value]) => value !== 'AI' || targetMode === 'ai')
                      .map(([value, label]) => (
                        <option key={value} value={value}>
                          {label}
                        </option>
                      ))}
                  </select>
                </label>
                <p className="source-change-bundle__hint">
                  {targetStatus === 'AI' &&
                    'AI recommends Accepted or Needs review for each adapted translation. Missing recommendations default to Needs review. '}
                  {targetMode === 'keep'
                    ? 'Status applies to translations added or overwritten.'
                    : 'Status applies to the chosen target locales, including translations whose text stays unchanged. Other locales keep their original status.'}{' '}
                  Existing translations kept unchanged retain their status. Preserved and read-only
                  translations are copied unchanged with their original status. Translations that
                  fail integrity checks are marked Rejected and excluded from output, overriding
                  this choice.
                </p>
              </section>
              <section className="source-change-bundle__section" aria-label="Batch review options">
                <label className="source-change-bundle__checkbox">
                  <input
                    type="checkbox"
                    checked={openReview}
                    disabled={locked}
                    onChange={(event) => {
                      setOpenReview(event.target.checked);
                      invalidate();
                    }}
                  />
                  Open review setup after applying
                </label>
                <p className="source-change-bundle__hint">
                  Save the prepared sources in a new collection, then choose locales, team, and
                  other options on the review project page.
                </p>
              </section>
            </div>
          )}
          {preview && (
            <div
              className="source-change-batch__results"
              ref={resultsRef}
              aria-label="Source previews"
              tabIndex={0}
            >
              {!preview.strings.length ? (
                <p>No sources change with this replacement.</p>
              ) : !visibleStrings.length ? (
                <p>No {filter} sources to show.</p>
              ) : (
                <div className="source-change-batch__items">
                  {visibleStrings.map((source) => (
                    <SourceChangeBatchSource
                      aiRecommendations={
                        targetStatus === 'AI' ? preview.aiRecommendations : undefined
                      }
                      key={source.itemId}
                      source={source}
                      find={find}
                      replacement={replacement}
                      result={results[source.itemId] ?? previewById.get(source.itemId)}
                      selected={!execution || execution.itemIds.includes(source.itemId)}
                      busy={Boolean(busy)}
                      onClose={onClose}
                    />
                  ))}
                </div>
              )}
            </div>
          )}
          <footer className="source-change-batch__footer">
            {progress && (
              <div className="source-change-batch__progress" role="status">
                <span>
                  {progress.phase}: {progress.completed}
                  {progress.total !== undefined ? ` / ${progress.total}` : ''}
                </span>
                {busy && (
                  <progress
                    value={progress.total === undefined ? undefined : progress.completed}
                    max={progress.total || 1}
                  />
                )}
              </div>
            )}
            {error && (
              <p className="source-change-bundle__error" role="alert">
                {error}
              </p>
            )}

            {blocked > 0 && !execution && (
              <p className="source-change-batch__blocked-explanation">
                {ready.length
                  ? 'Some source changes could not be prepared. Check the reasons in the Blocked list and exclude those sources to apply the ready ones.'
                  : 'No source changes are ready to apply. Check the reasons in the Blocked list, resolve the reported issues, then preview again.'}
              </p>
            )}
            {blocked > 0 && ready.length > 0 && !execution && (
              <label className="source-change-bundle__checkbox">
                <input
                  type="checkbox"
                  checked={excludeBlocked}
                  disabled={Boolean(busy)}
                  onChange={(event) => setExcludeBlocked(event.target.checked)}
                />
                Exclude {blocked} blocked sources and apply only the {ready.length} ready sources
              </label>
            )}
            {execution && (
              <p>
                {savedCount} / {execution.itemIds.length} selected sources prepared.{' '}
                {Object.values(results).filter((item) => !successful(item)).length} conflicts or
                failed source changes.
              </p>
            )}
            <div className="source-change-batch__notices">
              {execution?.openReview && !allSaved && !busy && (
                <p>
                  Review setup opens after all {execution.itemIds.length} selected sources are
                  prepared.
                </p>
              )}
              {execution?.openReview && allSaved && !reviewOpened && !busy && (
                <p className="source-change-bundle__hint">
                  Your sources are prepared. Retry opening review setup without applying them again.
                </p>
              )}
              {execution && !allSaved && !busy && (
                <p className="source-change-bundle__hint">
                  This batch is fixed for safe retry. Successful chunks are retained; retry resumes
                  pending or conflicted chunks using the same import and payload. Download the
                  prepared batch and receipt before closing.
                </p>
              )}
              {savedCount > 0 && (
                <p>
                  Your normal source push or virtual-asset update is still required to activate the
                  prepared sources.
                </p>
              )}
            </div>
            <div className="modal__actions">
              {(preview || execution) && ready.length > 0 && (
                <button
                  className="modal__button"
                  disabled={!execution && blocked > 0 && !excludeBlocked}
                  onClick={() => download(false)}
                >
                  Download prepared batch
                </button>
              )}
              {execution && (
                <button className="modal__button" onClick={() => download(true)}>
                  Download receipt
                </button>
              )}
              {!preview && !execution && (
                <button
                  className="modal__button modal__button--primary"
                  disabled={Boolean(busy) || !find || find === replacement || invalidTargets}
                  onClick={() => void prepare()}
                >
                  {busy === 'preview' ? 'Building preview…' : 'Preview all matching sources'}
                </button>
              )}
              {preview && ready.length > 0 && !execution && (
                <button
                  className="modal__button modal__button--primary"
                  disabled={
                    Boolean(busy) || !preview || !ready.length || (blocked > 0 && !excludeBlocked)
                  }
                  onClick={() => void apply()}
                >
                  Apply {ready.length} ready sources
                </button>
              )}
              {execution && !finished && !busy && (
                <button
                  className="modal__button modal__button--primary"
                  onClick={() => void apply()}
                >
                  {allSaved && execution.openReview ? 'Open review setup' : 'Retry remaining batch'}
                </button>
              )}
              {busy === 'apply' && (
                <button
                  className="modal__button"
                  onClick={() => {
                    pause.current = true;
                  }}
                >
                  Pause after current chunk
                </button>
              )}
            </div>
          </footer>
        </div>
      </Modal>
      <ConfirmModal
        open={showClose}
        title={execution ? 'Close this batch?' : 'Discard batch preview?'}
        body={
          execution
            ? 'Download the prepared batch and receipt first if you need to resume later. Sources already prepared stay saved.'
            : 'Your preview has not been applied.'
        }
        confirmLabel="Close batch"
        cancelLabel="Keep working"
        onConfirm={onClose}
        onCancel={() => setShowClose(false)}
      />
    </>
  );
}
function errorMessage(error: unknown) {
  return error instanceof Error ? error.message : 'The batch request failed.';
}
