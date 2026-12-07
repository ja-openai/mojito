import { useQuery } from '@tanstack/react-query';
import { type MutableRefObject, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';

import { fetchGlossaries } from '../../api/glossaries';
import type { ApiRepository } from '../../api/repositories';
import type { TextUnitSearchRequest } from '../../api/text-units';
import { LocalePill } from '../../components/LocalePill';
import { isMf2Message } from '../../components/mf2/messageFormat';
import { Mf2DocumentPreview } from '../../components/mf2/Mf2DocumentPreview';
import {
  Mf2TranslationEditor,
  type Mf2TranslationEditorSnapshot,
} from '../../components/mf2/Mf2TranslationEditor';
import { Modal } from '../../components/Modal';
import { PillDropdown } from '../../components/PillDropdown';
import { ReviewEditFeedback } from '../../components/review-feedback/ReviewEditFeedback';
import type { TranslationEditorHandle } from '../../components/TranslationEditorHandle';
import {
  TranslationTextEditor,
  type TranslationTextEditorKeyDownEvent,
} from '../../components/TranslationTextEditor';
import { getRowHeightPx } from '../../components/virtual/getRowHeightPx';
import { useMeasuredRowRefs } from '../../components/virtual/useMeasuredRowRefs';
import { useVirtualRows } from '../../components/virtual/useVirtualRows';
import { VirtualList } from '../../components/virtual/VirtualList';
import type { VisibleTextMarksMode } from '../../components/VisibleTextEditor';
import { VisibleTextRenderer } from '../../components/VisibleTextRenderer';
import { useProtectedTextTokenGuard } from '../../hooks/useProtectedTextTokenGuard';
import type { TextUnitFeedbackWidget } from '../../hooks/useTextUnitReviewFeedback';
import { formatLocalDateTime, getLocalAndUtcDateTimeTooltip } from '../../utils/dateTime';
import type { GlossaryWorkbenchContext } from '../../utils/glossaryWorkbench';
import { isPrimaryActionShortcut } from '../../utils/keyboardShortcuts';
import { isRtlLocale } from '../../utils/localeDirection';
import { getNonRootRepositoryLocaleTags } from '../../utils/repositoryLocales';
import { buildTextUnitDetailPath } from './workbench-helpers';
import { saveWorkbenchSessionSearch, WORKBENCH_SESSION_QUERY_KEY } from './workbench-session-state';
import type { WorkbenchDiffModalData, WorkbenchRow } from './workbench-types';

type WorkbenchBodyProps = {
  sourceOnly?: boolean;
  rows: WorkbenchRow[];
  editingRowId: string | null;
  editingValue: string;
  feedbackWidget?: TextUnitFeedbackWidget | null;
  editedRowIds: Set<string>;
  statusSavingRowIds: Set<string>;
  onShowDiff: (rowId: string) => void;
  onStartEditing: (rowId: string, translation: string | null) => void;
  onCancelEditing: () => void;
  onSaveEditing: () => void;
  canSaveEditing: boolean;
  onChangeEditingValue: (value: string) => void;
  onChangeStatus: (rowId: string, status: string) => void;
  statusOptions: string[];
  translationInputRef: MutableRefObject<TranslationEditorHandle | null>;
  registerRowRef: (rowId: string, element: HTMLDivElement | null) => void;
  isSaving: boolean;
  saveErrorMessage: string | null;
  isRepositoryLoading: boolean;
  repositoryErrorMessage: string | null;
  canSearch: boolean;
  isSearchLoading: boolean;
  searchErrorMessage: string | null;
  onRetrySearch: () => void;
  hasSearched: boolean;
  activeSearchRequest: TextUnitSearchRequest | null;
  repositories: ApiRepository[];
  onAddToCollection: (tmTextUnitId: number, repositoryId: number | null) => void;
  onRemoveFromCollection: (tmTextUnitId: number) => void;
  activeCollectionIds: Set<number>;
  activeCollectionName: string | null;
  glossaryContext: GlossaryWorkbenchContext | null;
  restoreScrollTop: number | null;
  restoreRowId: string | null;
  restoreRowOffset: number | null;
  onRestoreScrollConsumed: () => void;
  onOpenDetails: (row: WorkbenchRow, scrollTop: number, rowOffset: number) => void;
  detailLinkHash: string;
  isVisibleTextEditorEnabled: boolean;
  translationMarksMode: VisibleTextMarksMode;
  showProtectedTokens: boolean;
  showDateMetadata: boolean;
  showSavedBy: boolean;
};

type GlossaryWorkbenchTarget = {
  glossaryId: number;
  glossaryName: string;
};

const getGlossaryWorkbenchKey = (repositoryName: string, assetPath: string | null | undefined) =>
  `${repositoryName.trim().toLowerCase()}\u0000${(assetPath ?? '').trim().toLowerCase()}`;

const normalizeWorkbenchToken = (value: string | null | undefined) =>
  (value ?? '').trim().toLowerCase();

export function WorkbenchBody({
  sourceOnly = false,
  rows,
  editingRowId,
  editingValue,
  feedbackWidget,
  editedRowIds,
  statusSavingRowIds,
  onShowDiff,
  onStartEditing,
  onCancelEditing,
  onSaveEditing,
  canSaveEditing,
  onChangeEditingValue,
  onChangeStatus,
  statusOptions,
  translationInputRef,
  registerRowRef,
  isSaving,
  saveErrorMessage,
  isRepositoryLoading,
  repositoryErrorMessage,
  canSearch,
  isSearchLoading,
  searchErrorMessage,
  onRetrySearch,
  hasSearched,
  activeSearchRequest,
  repositories,
  onAddToCollection,
  onRemoveFromCollection,
  activeCollectionIds,
  activeCollectionName,
  glossaryContext,
  restoreScrollTop,
  restoreRowId,
  restoreRowOffset,
  onRestoreScrollConsumed,
  onOpenDetails,
  detailLinkHash,
  isVisibleTextEditorEnabled,
  translationMarksMode,
  showProtectedTokens,
  showDateMetadata,
  showSavedBy,
}: WorkbenchBodyProps) {
  const navigate = useNavigate();
  const [editingMarksMode, setEditingMarksMode] = useState(translationMarksMode);
  useEffect(() => {
    setEditingMarksMode(translationMarksMode);
  }, [editingRowId, translationMarksMode]);
  const editingRow = editingRowId ? rows.find((row) => row.id === editingRowId) : null;
  const editingRowIsMf2 = Boolean(
    editingRow &&
    isMf2Message({
      messageFormat: editingRow.messageFormat,
      source: editingRow.source,
    }),
  );
  const [mf2Validation, setMf2Validation] = useState<{
    documentKey: string;
    errorCount: number;
  } | null>(null);
  const editingTextTokenGuard = useProtectedTextTokenGuard(
    editingValue,
    isVisibleTextEditorEnabled && editingRowId && !editingRowIsMf2 ? 'icu-html' : 'none',
  );
  const registerRowRefRef = useRef(registerRowRef);
  const setTranslationInputRef = useCallback(
    (editor: TranslationEditorHandle | null) => {
      translationInputRef.current = editor;
    },
    [translationInputRef],
  );

  // Keep latest callback without changing ref callback identities.
  registerRowRefRef.current = registerRowRef;

  const hasRows = rows.length > 0;
  const glossaryQuery = useQuery({
    queryKey: ['workbench-glossary-affordances'],
    queryFn: () => fetchGlossaries({ limit: 200 }),
    enabled: hasRows,
    staleTime: 60_000,
  });
  const glossaryTargetByWorkbenchKey = useMemo(() => {
    const glossaries = glossaryQuery.data?.glossaries ?? [];
    const targets = new Map<string, GlossaryWorkbenchTarget>();
    if (glossaryContext) {
      targets.set(
        getGlossaryWorkbenchKey(glossaryContext.backingRepositoryName, glossaryContext.assetPath),
        {
          glossaryId: glossaryContext.glossaryId,
          glossaryName: glossaryContext.glossaryName,
        },
      );
    }
    glossaries
      .filter((glossary) => Boolean(glossary.backingRepository.name && glossary.assetPath))
      .forEach((glossary) => {
        const key = getGlossaryWorkbenchKey(glossary.backingRepository.name, glossary.assetPath);
        if (!targets.has(key)) {
          targets.set(key, {
            glossaryId: glossary.id,
            glossaryName: glossary.name,
          });
        }
      });
    return targets;
  }, [glossaryContext, glossaryQuery.data?.glossaries]);
  const getGlossaryTargetForRow = useCallback(
    (row: WorkbenchRow) => {
      if (
        glossaryContext &&
        normalizeWorkbenchToken(row.repositoryName) ===
          normalizeWorkbenchToken(glossaryContext.backingRepositoryName) &&
        (!row.assetPath ||
          normalizeWorkbenchToken(row.assetPath) ===
            normalizeWorkbenchToken(glossaryContext.assetPath))
      ) {
        return {
          glossaryId: glossaryContext.glossaryId,
          glossaryName: glossaryContext.glossaryName,
        };
      }
      return glossaryTargetByWorkbenchKey.get(
        getGlossaryWorkbenchKey(row.repositoryName, row.assetPath),
      );
    },
    [glossaryContext, glossaryTargetByWorkbenchKey],
  );

  const showNoResults =
    hasSearched &&
    canSearch &&
    !isRepositoryLoading &&
    !isSearchLoading &&
    !repositoryErrorMessage &&
    !searchErrorMessage &&
    !saveErrorMessage &&
    rows.length === 0;

  const showRepositoryLoading =
    isRepositoryLoading &&
    !repositoryErrorMessage &&
    !searchErrorMessage &&
    !saveErrorMessage &&
    rows.length === 0;

  const showEmptyPrompt =
    !hasSearched &&
    !isRepositoryLoading &&
    !repositoryErrorMessage &&
    !searchErrorMessage &&
    !saveErrorMessage;

  const showSearchLoading =
    isSearchLoading &&
    !isRepositoryLoading &&
    !repositoryErrorMessage &&
    !searchErrorMessage &&
    !saveErrorMessage &&
    rows.length === 0;

  const [showSearchOverlay, setShowSearchOverlay] = useState(false);
  const [openStatusRowId, setOpenStatusRowId] = useState<string | null>(null);
  useEffect(() => {
    if (!isSearchLoading) {
      setShowSearchOverlay(false);
      return;
    }
    // Avoid flicker for fast searches.
    const timeout = window.setTimeout(() => setShowSearchOverlay(true), 180);
    return () => window.clearTimeout(timeout);
  }, [isSearchLoading]);

  const isShowingStaleResults = showSearchOverlay && isSearchLoading && rows.length > 0;
  const showInlineErrorNotice =
    hasRows &&
    (Boolean(repositoryErrorMessage) || Boolean(saveErrorMessage) || Boolean(searchErrorMessage));

  const getRepositoryScope = useCallback(
    (row: WorkbenchRow): { repoId: number; localeTags: string[] } | null => {
      const repository = repositories.find((repo) => repo.name === row.repositoryName);
      const repoId =
        repository?.id ??
        (activeSearchRequest?.repositoryIds?.length === 1
          ? activeSearchRequest.repositoryIds[0]
          : null);
      if (!repoId) {
        return null;
      }

      const repoLocales = repository ? getNonRootRepositoryLocaleTags(repository) : [];
      const localeTags =
        repoLocales.length > 0
          ? repoLocales
          : activeSearchRequest?.localeTags?.length
            ? activeSearchRequest.localeTags
            : [row.locale];

      if (!localeTags.length) {
        return null;
      }

      return { repoId, localeTags };
    },
    [activeSearchRequest, repositories],
  );

  const openTextUnitLink = useCallback(
    (row: WorkbenchRow) => {
      const scope = getRepositoryScope(row);
      if (!scope) {
        return;
      }

      const request: TextUnitSearchRequest = {
        repositoryIds: [scope.repoId],
        localeTags: scope.localeTags,
        searchAttribute: 'tmTextUnitIds',
        searchType: 'exact',
        searchText: String(row.tmTextUnitId),
        offset: 0,
      };

      const sessionKey = saveWorkbenchSessionSearch(request);
      const params = new URLSearchParams();
      params.set(WORKBENCH_SESSION_QUERY_KEY, sessionKey);
      void navigate(`/workbench?${params.toString()}`);
    },
    [getRepositoryScope, navigate],
  );

  const openAssetLink = useCallback(
    (row: WorkbenchRow) => {
      if (!row.assetPath) {
        return;
      }
      const scope = getRepositoryScope(row);
      if (!scope) {
        return;
      }

      const request: TextUnitSearchRequest = {
        sourceOnly,
        repositoryIds: [scope.repoId],
        localeTags: scope.localeTags,
        searchAttribute: 'asset',
        searchType: 'exact',
        searchText: row.assetPath,
        offset: 0,
      };

      const sessionKey = saveWorkbenchSessionSearch(request);
      const params = new URLSearchParams();
      params.set(WORKBENCH_SESSION_QUERY_KEY, sessionKey);
      void navigate(`/workbench?${params.toString()}`);
    },
    [getRepositoryScope, navigate, sourceOnly],
  );

  const openGlossaryTerm = useCallback(
    (row: WorkbenchRow, glossaryTarget: GlossaryWorkbenchTarget) => {
      const params = new URLSearchParams();
      params.set('termId', String(row.tmTextUnitId));
      void navigate(`/glossaries/${glossaryTarget.glossaryId}?${params.toString()}`);
    },
    [navigate],
  );

  const scrollElementRef = useRef<HTMLDivElement>(null);
  const [highlightedReturnRowId, setHighlightedReturnRowId] = useState<string | null>(null);

  useEffect(() => {
    if (!highlightedReturnRowId) return;
    const timeout = window.setTimeout(() => setHighlightedReturnRowId(null), 2500);
    return () => window.clearTimeout(timeout);
  }, [highlightedReturnRowId]);

  const estimateSize = useCallback(
    () =>
      getRowHeightPx({
        element: scrollElementRef.current,
        cssVariable: '--workbench-row-height',
        defaultRem: 11.875,
      }),
    [],
  );
  const getItemKey = useCallback((index: number) => rows[index]?.id ?? index, [rows]);

  const {
    items: virtualItems,
    totalSize,
    measureElement,
    scrollToIndex,
    virtualizer,
  } = useVirtualRows<HTMLDivElement>({
    count: rows.length,
    getItemKey,
    estimateSize,
    getScrollElement: () => scrollElementRef.current,
    overscan: 6,
  });

  useEffect(() => {
    if ((restoreScrollTop === null && restoreRowId === null) || !hasSearched || isSearchLoading) {
      return;
    }
    const element = scrollElementRef.current;
    const rowIndex = rows.findIndex((row) => row.id === restoreRowId);
    const rowElement = element
      ? Array.from(element.querySelectorAll<HTMLElement>('[data-workbench-row-id]')).find(
          (row) => row.dataset.workbenchRowId === restoreRowId,
        )
      : undefined;
    if (rowIndex >= 0 && !rowElement) {
      // The originating row may be outside the currently rendered virtual window.
      scrollToIndex(rowIndex, { align: 'center' });
      return;
    }
    let frame: number;
    let corrections = 0;
    const restorePosition = () => {
      if (element && rowElement && restoreRowOffset !== null) {
        const actualOffset =
          rowElement.getBoundingClientRect().top - element.getBoundingClientRect().top;
        const target = Math.max(
          0,
          Math.min(
            element.scrollTop + actualOffset - restoreRowOffset,
            element.scrollHeight - element.clientHeight,
          ),
        );
        // Replace the virtualizer's index target, then allow row measurements to settle.
        if (corrections === 0 || (Math.abs(target - element.scrollTop) > 1 && corrections < 3)) {
          virtualizer.scrollToOffset(target);
          corrections++;
          frame = window.requestAnimationFrame(restorePosition);
          return;
        }
      } else if (rowIndex >= 0) {
        scrollToIndex(rowIndex, { align: 'auto' });
      } else if (restoreScrollTop !== null) {
        virtualizer.scrollToOffset(restoreScrollTop);
      }
      if (rowElement) {
        setHighlightedReturnRowId(restoreRowId);
        rowElement
          .querySelector<HTMLAnchorElement>('[data-workbench-details]')
          ?.focus({ preventScroll: true });
      }
      onRestoreScrollConsumed();
    };
    frame = window.requestAnimationFrame(restorePosition);
    return () => window.cancelAnimationFrame(frame);
  }, [
    hasSearched,
    isSearchLoading,
    onRestoreScrollConsumed,
    restoreRowId,
    restoreRowOffset,
    restoreScrollTop,
    rows,
    scrollToIndex,
    virtualItems,
    virtualizer,
  ]);

  const { getRowRef } = useMeasuredRowRefs<string, HTMLDivElement>({
    measureElement,
    onAssign: (rowId, element) => {
      registerRowRefRef.current(rowId, element);
    },
  });

  return (
    <div className={`workbench-page__body${sourceOnly ? ' workbench-page__body--source' : ''}`}>
      <div className="workbench-page__table-header">
        <div className="workbench-page__table-header-cell">Text unit (id, asset, repository)</div>
        <div className="workbench-page__table-header-cell workbench-page__table-header-cell--source">
          Source &amp; comment
        </div>
        {sourceOnly ? (
          <div className="workbench-page__table-header-cell">Properties</div>
        ) : (
          <>
            <div className="workbench-page__table-header-cell workbench-page__table-header-cell--translation">
              Translation
            </div>
            <div className="workbench-page__table-header-cell workbench-page__table-header-cell--locale">
              Locale
            </div>
            <div className="workbench-page__table-header-cell workbench-page__table-header-cell--status">
              Status
            </div>
          </>
        )}
      </div>
      <div
        className="workbench-page__rows-frame"
        data-stale={isShowingStaleResults ? 'true' : undefined}
      >
        {showInlineErrorNotice ? (
          <div className="workbench-page__notice">
            <div className="workbench-page__notice-text">
              {repositoryErrorMessage ?? saveErrorMessage ?? searchErrorMessage}
            </div>
            {searchErrorMessage ? (
              <button type="button" className="workbench-status__retry" onClick={onRetrySearch}>
                Retry
              </button>
            ) : null}
          </div>
        ) : null}
        {isShowingStaleResults ? (
          <div className="workbench-page__search-overlay" aria-hidden="true">
            <span className="spinner spinner--md" />
          </div>
        ) : null}
        {showNoResults ||
        showEmptyPrompt ||
        showSearchLoading ||
        showRepositoryLoading ||
        (!hasRows && (repositoryErrorMessage || saveErrorMessage || searchErrorMessage)) ? (
          <div className="workbench-page__rows">
            <div className="workbench-page__empty">
              <div className="workbench-page__empty-text hint">
                {repositoryErrorMessage ? (
                  repositoryErrorMessage
                ) : saveErrorMessage ? (
                  saveErrorMessage
                ) : searchErrorMessage ? (
                  <>
                    <span>{searchErrorMessage}</span>
                    <div className="workbench-page__empty-action">
                      <button
                        type="button"
                        className="workbench-status__retry"
                        onClick={onRetrySearch}
                      >
                        Retry
                      </button>
                    </div>
                  </>
                ) : showRepositoryLoading ? (
                  <>
                    <span className="workbench-page__empty-spinner" aria-hidden="true">
                      <span className="spinner" />
                    </span>
                    <span>Loading repositories…</span>
                  </>
                ) : showSearchLoading ? (
                  <>
                    <span className="workbench-page__empty-spinner" aria-hidden="true">
                      <span className="spinner" />
                    </span>
                    <span>Searching…</span>
                  </>
                ) : showNoResults ? (
                  'No results. Try a different search term, broaden your filters, or switch repositories/locales.'
                ) : canSearch ? (
                  'Searching…'
                ) : sourceOnly ? (
                  'Select a repository to search sources.'
                ) : (
                  'Select repositories & locales. Pick at least one of each to get started.'
                )}
              </div>
            </div>
          </div>
        ) : (
          <VirtualList
            scrollRef={scrollElementRef}
            items={virtualItems}
            totalSize={totalSize}
            renderRow={(virtualRow) => {
              const row = rows[virtualRow.index];
              if (!row) {
                return null;
              }

              const isEditing = editingRowId === row.id;
              const rowIsMf2 = isMf2Message({
                messageFormat: row.messageFormat,
                source: row.source,
              });
              const useAssistedMf2 = rowIsMf2 && isVisibleTextEditorEnabled && showProtectedTokens;
              const useMf2TranslationEditor = useAssistedMf2 && isEditing;
              const useAssistedTranslationEditor =
                !rowIsMf2 && isVisibleTextEditorEnabled && isEditing;
              const useAssistedTranslationPreview =
                !rowIsMf2 && isVisibleTextEditorEnabled && !isEditing;
              const useAssistedSourcePreview = !rowIsMf2 && isVisibleTextEditorEnabled;
              const translationValue = isEditing ? editingValue : (row.translation ?? '');
              const translationDirection = isRtlLocale(row.locale) ? 'rtl' : 'ltr';
              const translationLocale = row.locale;
              const translationProtectedTokens = useAssistedTranslationEditor
                ? editingTextTokenGuard.protectedTokens
                : [];
              const translationProtectedDiagnostics = useAssistedTranslationEditor
                ? editingTextTokenGuard.diagnostics
                : [];
              const validateTranslationValue = useAssistedTranslationEditor
                ? editingTextTokenGuard.validateNextValue
                : undefined;
              const isStatusSaving = statusSavingRowIds.has(row.id);
              const isEdited = editedRowIds.has(row.id);
              const isStatusOpen = openStatusRowId === row.id;
              const mf2DocumentKey = `${row.id}:${row.source}:${row.translation ?? ''}`;
              const mf2ErrorCount =
                useMf2TranslationEditor && mf2Validation?.documentKey === mf2DocumentKey
                  ? mf2Validation.errorCount
                  : null;
              const mf2HasErrors =
                useMf2TranslationEditor && (mf2ErrorCount == null || mf2ErrorCount > 0);
              const canSaveRowEditing = canSaveEditing && !mf2HasErrors;
              const isUnused = !row.isUsed;
              const hasActiveCollection = Boolean(activeCollectionName);
              const isInCollection = hasActiveCollection
                ? activeCollectionIds.has(row.tmTextUnitId)
                : false;
              const glossaryTarget = getGlossaryTargetForRow(row);
              const collectionButtonLabel =
                hasActiveCollection && isInCollection ? 'In collection' : 'Add to collection';
              const handleTranslationKeyDown = (event: TranslationTextEditorKeyDownEvent) => {
                if (!isEditing || !row.canEdit || isSaving) {
                  return;
                }
                if (isPrimaryActionShortcut(event)) {
                  event.preventDefault();
                  if (canSaveRowEditing) {
                    onSaveEditing();
                  }
                }
              };
              const handleMf2Snapshot = (snapshot: Mf2TranslationEditorSnapshot) => {
                setMf2Validation({
                  documentKey: mf2DocumentKey,
                  errorCount: snapshot.diagnostics.filter(
                    (diagnostic) => diagnostic.severity === 'error',
                  ).length,
                });
              };

              return {
                key: row.id,
                className: `workbench-page__row${useMf2TranslationEditor ? ' workbench-page__row--mf2-editing' : ''}`,
                props: {
                  'data-index': virtualRow.index,
                  'data-workbench-row-id': row.id,
                  'data-returned': row.id === highlightedReturnRowId ? 'true' : undefined,
                  'data-status-open': isStatusOpen ? 'true' : undefined,
                  ref: getRowRef(row.id),
                },
                content: (
                  <>
                    <div className="workbench-page__cell workbench-page__cell--meta">
                      <div className="workbench-page__meta-link">
                        <span className="workbench-page__meta-id">{row.textUnitName}</span>
                        <button
                          type="button"
                          className="workbench-link-button"
                          onClick={(event) => {
                            event.stopPropagation();
                            openTextUnitLink(row);
                          }}
                          aria-label={`Open ${row.textUnitName} in workbench`}
                          title="Open in workbench"
                        >
                          ↗
                        </button>
                        {hasActiveCollection ? (
                          <button
                            type="button"
                            className={`workbench-collection__inline${isInCollection ? ' is-active' : ''}`}
                            onClick={(event) => {
                              event.stopPropagation();
                              if (isInCollection) {
                                onRemoveFromCollection(row.tmTextUnitId);
                              } else {
                                const scope = getRepositoryScope(row);
                                onAddToCollection(row.tmTextUnitId, scope?.repoId ?? null);
                              }
                            }}
                            title={`Add to ${activeCollectionName}`}
                          >
                            {collectionButtonLabel}
                          </button>
                        ) : null}
                      </div>
                      <div className="workbench-page__meta-link">
                        <span className="workbench-page__meta-asset">{row.assetPath ?? ''}</span>
                        {row.assetPath ? (
                          <button
                            type="button"
                            className="workbench-link-button"
                            onClick={(event) => {
                              event.stopPropagation();
                              openAssetLink(row);
                            }}
                            aria-label={`Open asset ${row.assetPath} in workbench`}
                            title="Open asset in workbench"
                          >
                            ↗
                          </button>
                        ) : null}
                        {glossaryTarget ? (
                          <button
                            type="button"
                            className="workbench-glossary-pill"
                            onClick={(event) => {
                              event.stopPropagation();
                              openGlossaryTerm(row, glossaryTarget);
                            }}
                            title={`Open ${row.textUnitName} in glossary ${glossaryTarget.glossaryName}`}
                          >
                            Glossary term
                          </button>
                        ) : null}
                      </div>
                      <div className="workbench-page__meta-link workbench-page__meta-link--stack">
                        <span className="workbench-page__repo-name">{row.repositoryName}</span>
                        {row.locations.length > 0 ? (
                          <span className="workbench-page__meta-location">
                            {row.locations.join(', ')}
                          </span>
                        ) : null}
                      </div>
                      {!sourceOnly && showDateMetadata ? <WorkbenchDateMetadata row={row} /> : null}
                      {!sourceOnly && showSavedBy && row.translation !== null ? (
                        <div className="workbench-page__saved-by">
                          <span className="workbench-page__saved-by-label">Saved by</span>
                          <span className="workbench-page__saved-by-value">
                            {row.translationCreatedByUsername?.trim() || 'unknown'}
                          </span>
                        </div>
                      ) : null}
                    </div>
                    <div className="workbench-page__cell workbench-page__cell--source">
                      {useAssistedMf2 ? (
                        <WorkbenchMf2Preview
                          ariaLabel="MF2 source"
                          marksMode={translationMarksMode}
                          value={row.source}
                        />
                      ) : !rowIsMf2 && useAssistedSourcePreview ? (
                        <VisibleTextRenderer
                          className="workbench-page__text-block workbench-page__source-text"
                          value={row.source ?? ''}
                          marksMode={translationMarksMode}
                          showProtectedTokens={showProtectedTokens}
                          spellCheck={false}
                          tokenMode="icu-html"
                        />
                      ) : !useMf2TranslationEditor ? (
                        <div className="workbench-page__text-block workbench-page__source-text">
                          {row.source ?? ''}
                        </div>
                      ) : null}
                      <div className="workbench-page__text-block workbench-page__source-comment">
                        {row.comment ?? ''}
                      </div>
                    </div>
                    {sourceOnly ? (
                      <div className="workbench-page__cell workbench-page__source-properties">
                        <div>
                          {row.isUsed ? 'Used' : 'Unused'}
                          {row.doNotTranslate ? ' · Do not translate' : ''}
                        </div>
                        {row.messageFormat ? <div>Format: {row.messageFormat}</div> : null}
                        {row.pluralForm ? <div>Plural form: {row.pluralForm}</div> : null}
                        {row.sourceCreatedDate ? (
                          <div title={getLocalAndUtcDateTimeTooltip(row.sourceCreatedDate)}>
                            Created: {formatLocalDateTime(row.sourceCreatedDate)}
                          </div>
                        ) : null}
                        <div className="workbench-page__translation-actions">
                          <button
                            type="button"
                            className="workbench-page__translation-button"
                            onClick={() => openTextUnitLink(row)}
                          >
                            View translations
                          </button>
                          <a
                            className="workbench-page__translation-button"
                            href={`/text-units/${row.tmTextUnitId}${detailLinkHash}`}
                          >
                            Details
                          </a>
                        </div>
                      </div>
                    ) : (
                      <>
                        <div
                          className={`workbench-page__cell workbench-page__cell--translation${
                            useMf2TranslationEditor ? ' workbench-page__cell--translation-mf2' : ''
                          }`}
                          data-editing={isEditing ? 'true' : undefined}
                        >
                          {useMf2TranslationEditor ? (
                            <Mf2TranslationEditor
                              className="workbench-page__mf2-editor"
                              documentKey={mf2DocumentKey}
                              locale={row.locale}
                              marksMode={editingMarksMode}
                              onChange={handleMf2Snapshot}
                              onChangeMarksMode={setEditingMarksMode}
                              onSubmit={() => {
                                if (canSaveRowEditing && !isSaving) {
                                  onSaveEditing();
                                }
                              }}
                              onTargetChange={onChangeEditingValue}
                              readOnly={!row.canEdit || isSaving}
                              ref={setTranslationInputRef}
                              showArgumentInputs={false}
                              showLocaleSelector={false}
                              showPreview={false}
                              showRuntimePreview
                              showSource={false}
                              source={row.source}
                              submitLabel="accept"
                              target={translationValue}
                            />
                          ) : useAssistedMf2 ? (
                            <WorkbenchMf2Preview
                              ariaLabel="MF2 translation editor"
                              disabled={!row.canEdit || isSaving}
                              emptyLabel=""
                              lang={translationLocale}
                              marksMode={translationMarksMode}
                              onFocus={
                                row.canEdit && !isSaving
                                  ? () => onStartEditing(row.id, row.translation)
                                  : undefined
                              }
                              value={translationValue}
                            />
                          ) : useAssistedTranslationPreview ? (
                            <VisibleTextRenderer
                              ariaLabel="Text editor"
                              className="workbench-page__translation-input"
                              value={translationValue}
                              disabled={!row.canEdit || isSaving}
                              lang={translationLocale}
                              dir={translationDirection}
                              marksMode={translationMarksMode}
                              showProtectedTokens={showProtectedTokens}
                              onFocus={
                                row.canEdit && !isSaving
                                  ? () => onStartEditing(row.id, row.translation)
                                  : undefined
                              }
                              spellCheck={true}
                              tokenMode="icu-html"
                            />
                          ) : (
                            <TranslationTextEditor
                              assisted={useAssistedTranslationEditor}
                              className="workbench-page__translation-input"
                              source={row.source}
                              value={translationValue}
                              onFocus={() => {
                                if (!isEditing && row.canEdit) {
                                  onStartEditing(row.id, row.translation);
                                }
                              }}
                              onChange={(nextValue) => {
                                if (isEditing) {
                                  onChangeEditingValue(nextValue);
                                }
                              }}
                              onKeyDown={isEditing ? handleTranslationKeyDown : undefined}
                              controlBar={
                                isEditing
                                  ? {
                                      marksMode: editingMarksMode,
                                      onChangeMarksMode: setEditingMarksMode,
                                      protectedTokenCount: translationProtectedTokens.length,
                                    }
                                  : undefined
                              }
                              disabled={!row.canEdit || isSaving}
                              readOnly={!isEditing || !row.canEdit || isSaving}
                              ref={isEditing ? setTranslationInputRef : undefined}
                              marksMode={isEditing ? editingMarksMode : translationMarksMode}
                              protectedDiagnostics={translationProtectedDiagnostics}
                              protectedTokens={translationProtectedTokens}
                              spellCheck={true}
                              lang={translationLocale}
                              dir={translationDirection}
                              validateNextValue={validateTranslationValue}
                            />
                          )}
                          {isEditing && feedbackWidget ? (
                            <ReviewEditFeedback
                              {...feedbackWidget}
                              disabled={feedbackWidget.disabled || isSaving || !row.canEdit}
                            />
                          ) : null}
                          <div className="workbench-page__translation-footer">
                            {isEdited ? (
                              <button
                                type="button"
                                className="workbench-page__edited-indicator"
                                onClick={() => onShowDiff(row.id)}
                              >
                                <span className="workbench-page__edited-dot" aria-hidden="true" />
                                <span className="workbench-page__edited-text">Edited</span>
                              </button>
                            ) : null}
                            <div className="workbench-page__translation-actions">
                              {isEditing ? (
                                <>
                                  <button
                                    type="button"
                                    className="workbench-page__translation-button workbench-page__translation-button--primary"
                                    onClick={(event) => {
                                      event.stopPropagation();
                                      onSaveEditing();
                                    }}
                                    disabled={!canSaveRowEditing || isSaving}
                                    title={
                                      !canSaveRowEditing
                                        ? mf2HasErrors
                                          ? 'Fix the MF2 errors before accepting.'
                                          : 'Already accepted. Edit the translation to save again.'
                                        : undefined
                                    }
                                  >
                                    <span>Accept</span>
                                  </button>
                                  <button
                                    type="button"
                                    className="workbench-page__translation-button"
                                    onClick={(event) => {
                                      event.stopPropagation();
                                      onCancelEditing();
                                    }}
                                    disabled={isSaving}
                                  >
                                    Cancel
                                  </button>
                                </>
                              ) : null}
                              <a
                                href={buildTextUnitDetailPath(row) + detailLinkHash}
                                data-workbench-details
                                className="workbench-page__translation-button"
                                onClick={(event) => {
                                  event.stopPropagation();
                                  if (
                                    event.button !== 0 ||
                                    event.metaKey ||
                                    event.ctrlKey ||
                                    event.shiftKey ||
                                    event.altKey
                                  ) {
                                    return;
                                  }
                                  event.preventDefault();
                                  const scroller = scrollElementRef.current;
                                  const rowElement =
                                    event.currentTarget.closest('[data-workbench-row-id]');
                                  const rowOffset =
                                    scroller && rowElement
                                      ? rowElement.getBoundingClientRect().top -
                                        scroller.getBoundingClientRect().top
                                      : 0;
                                  onOpenDetails(row, scroller?.scrollTop ?? 0, rowOffset);
                                }}
                              >
                                Details
                              </a>
                            </div>
                          </div>
                        </div>
                        <div className="workbench-page__cell workbench-page__cell--locale">
                          <LocalePill bcp47Tag={row.locale} labelMode="tag" />
                        </div>
                        <div className="workbench-page__cell workbench-page__cell--status">
                          <div className="workbench-page__status-stack">
                            {row.translation === null ? (
                              <span className="workbench-page__status-empty">—</span>
                            ) : (
                              <PillDropdown
                                align="right"
                                value={row.status}
                                options={statusOptions.map((status) => ({
                                  value: status,
                                  label: status,
                                }))}
                                onChange={(next) => onChangeStatus(row.id, next)}
                                disabled={Boolean(editingRowId) || isStatusSaving || !row.canEdit}
                                aria-label="Translation status"
                                isOpen={isStatusOpen}
                                onOpenChange={(nextOpen) => {
                                  setOpenStatusRowId((current) => {
                                    if (nextOpen) {
                                      return row.id;
                                    }
                                    return current === row.id ? null : current;
                                  });
                                }}
                              />
                            )}
                            {isUnused ? (
                              <span
                                className="workbench-page__unused-pill"
                                aria-label="Unused text unit"
                              >
                                Unused
                              </span>
                            ) : null}
                          </div>
                        </div>
                      </>
                    )}
                  </>
                ),
              };
            }}
          />
        )}
      </div>
    </div>
  );
}

function WorkbenchMf2Preview({
  ariaLabel,
  disabled = false,
  emptyLabel = 'Empty message',
  lang,
  marksMode,
  onFocus,
  value,
}: {
  ariaLabel: string;
  disabled?: boolean;
  emptyLabel?: string;
  lang?: string;
  marksMode: VisibleTextMarksMode;
  onFocus?: () => void;
  value: string;
}) {
  const isEmpty = value.trim().length === 0;
  const isInteractive = Boolean(onFocus) && !disabled;

  return (
    <div
      aria-disabled={disabled || undefined}
      aria-description={
        isEmpty
          ? undefined
          : 'Shaded syntax is protected. Translate the message bodies on a plain background; blue inline placeholders stay protected.'
      }
      aria-label={ariaLabel}
      aria-multiline="true"
      aria-readonly="true"
      className={`workbench-page__mf2-preview${isInteractive ? ' is-interactive' : ''}`}
      onFocus={isInteractive ? onFocus : undefined}
      role="textbox"
      tabIndex={isInteractive ? 0 : undefined}
    >
      <Mf2DocumentPreview
        lang={lang}
        marksMode={isEmpty ? 'off' : marksMode}
        value={isEmpty ? emptyLabel : value}
      />
    </div>
  );
}

function WorkbenchDateMetadata({ row }: { row: WorkbenchRow }) {
  const dates = [
    row.sourceCreatedDate ? { label: 'Created', value: row.sourceCreatedDate } : null,
    row.translationCreatedDate ? { label: 'Translated', value: row.translationCreatedDate } : null,
  ].filter((item): item is { label: string; value: string } => item !== null);

  if (dates.length === 0) {
    return null;
  }

  return (
    <div className="workbench-page__date-meta" aria-label="Text unit dates">
      {dates.map((date) => {
        const displayValue = formatLocalDateTime(date.value, date.value);
        const tooltip = getLocalAndUtcDateTimeTooltip(date.value) ?? displayValue;
        return (
          <span key={date.label} className="workbench-page__date-item">
            <span className="workbench-page__date-label">{date.label}</span>
            <time dateTime={date.value} title={tooltip} className="workbench-page__date-value">
              {displayValue}
            </time>
          </span>
        );
      })}
    </div>
  );
}

type DiffModalProps = {
  data: WorkbenchDiffModalData | null;
  onClose: () => void;
};

export function DiffModal({ data, onClose }: DiffModalProps) {
  if (!data) {
    return null;
  }

  const beforeTarget = data.baselineTarget ?? '';
  const afterTarget = data.latestTarget ?? '';
  const beforeStatus = data.baselineStatusLabel;
  const afterStatus = data.latestStatusLabel;

  return (
    <Modal open size="xl" ariaLabel="Edit diff" onClose={onClose} closeOnBackdrop>
      <div className="modal__header workbench-diff-modal__header">
        <div className="modal__title workbench-diff-modal__title">Changes</div>
        <button type="button" className="modal__button" onClick={onClose}>
          Close
        </button>
      </div>

      <div className="workbench-diff-modal__meta">
        <div className="workbench-diff-modal__meta-line">
          <span className="workbench-diff-modal__meta-key">String</span>
          <span className="workbench-diff-modal__meta-value">{data.textUnitName}</span>
        </div>
        <div className="workbench-diff-modal__meta-line">
          <span className="workbench-diff-modal__meta-key">Locale</span>
          <span className="workbench-diff-modal__meta-value">{data.locale}</span>
        </div>
        <div className="workbench-diff-modal__meta-line">
          <span className="workbench-diff-modal__meta-key">Repo</span>
          <span className="workbench-diff-modal__meta-value">{data.repositoryName}</span>
        </div>
        {data.assetPath ? (
          <div className="workbench-diff-modal__meta-line">
            <span className="workbench-diff-modal__meta-key">Asset</span>
            <span className="workbench-diff-modal__meta-value">{data.assetPath}</span>
          </div>
        ) : null}
      </div>

      <div className="workbench-diff-modal__grid">
        <div className="workbench-diff-modal__column">
          <div className="workbench-diff-modal__column-title">Before</div>
          <div className="workbench-diff-modal__field">
            <div className="workbench-diff-modal__field-label">Variant</div>
            <div className="workbench-diff-modal__field-value">{data.baselineVariantId ?? '—'}</div>
          </div>
          <div className="workbench-diff-modal__field">
            <div className="workbench-diff-modal__field-label">Status</div>
            <div className="workbench-diff-modal__field-value">{beforeStatus}</div>
          </div>
          <div className="workbench-diff-modal__field">
            <div className="workbench-diff-modal__field-label">Translation</div>
            <pre className="workbench-diff-modal__code">{beforeTarget}</pre>
          </div>
        </div>

        <div className="workbench-diff-modal__column">
          <div className="workbench-diff-modal__column-title">After</div>
          <div className="workbench-diff-modal__field">
            <div className="workbench-diff-modal__field-label">Variant</div>
            <div className="workbench-diff-modal__field-value">{data.savedVariantId ?? '—'}</div>
          </div>
          <div className="workbench-diff-modal__field">
            <div className="workbench-diff-modal__field-label">Status</div>
            <div className="workbench-diff-modal__field-value">{afterStatus}</div>
          </div>
          <div className="workbench-diff-modal__field">
            <div className="workbench-diff-modal__field-label">Translation</div>
            <pre className="workbench-diff-modal__code">{afterTarget}</pre>
          </div>
        </div>
      </div>
    </Modal>
  );
}
