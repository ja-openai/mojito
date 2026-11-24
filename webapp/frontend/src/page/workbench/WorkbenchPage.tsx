import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useLocation, useNavigate, useSearchParams } from 'react-router-dom';

import type { TextUnitSearchRequest } from '../../api/text-units';
import { useUser } from '../../hooks/useUser';
import type { GlossaryWorkbenchContext } from '../../utils/glossaryWorkbench';
import { canEditLocale as canEditLocaleForUser } from '../../utils/permissions';
import { getNonRootRepositoryLocaleTags } from '../../utils/repositoryLocales';
import { useWorkbenchCollections } from './useWorkbenchCollections';
import { useWorkbenchEdits } from './useWorkbenchEdits';
import { useWorkbenchSearch } from './useWorkbenchSearch';
import { buildWorkbenchDetailHash } from './workbench-detail-link';
import {
  buildTextUnitDetailPath,
  clampWorksetSize,
  serializeSearchRequest,
} from './workbench-helpers';
import {
  hasLegacyWorkbenchSearchParams,
  legacyWorkbenchLinkErrorTitle,
  resolveLegacyWorkbenchLink,
} from './workbench-legacy-links';
import {
  loadWorkbenchSessionSearch,
  saveWorkbenchSessionSearch,
  WORKBENCH_SESSION_QUERY_KEY,
} from './workbench-session-state';
import { loadWorkbenchShare } from './workbench-share';
import type {
  WorkbenchCollection,
  WorkbenchReturnState,
  WorkbenchRow,
  WorkbenchShareOverrides,
} from './workbench-types';
import { WorkbenchPageView } from './WorkbenchPageView';

const statusOptions = ['Accepted', 'To review', 'To translate', 'Rejected'];
const localePromptBody =
  'Pick one or more locales to open these collection results.\n\nIf you are working across repositories with different locale sets, select multiple locales to see all text units.';
const localePromptTitle = 'Choose a locale';

type WorkbenchLocationState = { workbenchSearch?: TextUnitSearchRequest | null } & Record<
  string,
  unknown
> & {
    localePrompt?: boolean;
    workbenchScrollTop?: number | null;
    workbenchRowId?: string | null;
    workbenchReturn?: WorkbenchReturnState;
    glossaryContext?: GlossaryWorkbenchContext | null;
  };

function isWorkbenchLocationState(state: unknown): state is WorkbenchLocationState {
  return typeof state === 'object' && state !== null && 'workbenchSearch' in state;
}

function toLocalInput(value: Date) {
  const tzOffset = value.getTimezoneOffset() * 60000;
  const local = new Date(value.getTime() - tzOffset);
  return local.toISOString().slice(0, 16);
}

export function WorkbenchPage() {
  const [pendingCollectionOpenId, setPendingCollectionOpenId] = useState<string | null>(null);
  const [shareOverrides, setShareOverrides] = useState<WorkbenchShareOverrides | null>(null);
  const location = useLocation();
  const locationState = (location.state as WorkbenchLocationState | null) ?? null;
  const returnState = locationState?.workbenchReturn;
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const shareId = searchParams.get('shareId');
  const hasLegacyWorkbenchLink = useMemo(
    () => hasLegacyWorkbenchSearchParams(searchParams),
    [searchParams],
  );
  const wsId = hasLegacyWorkbenchLink ? null : searchParams.get(WORKBENCH_SESSION_QUERY_KEY);
  const deepLinkTmId = searchParams.get('tmTextUnitId');
  const deepLinkLocaleTags = useMemo(
    () => searchParams.getAll('locale').filter(Boolean),
    [searchParams],
  );
  const deepLinkLocaleKey = deepLinkLocaleTags.join('\u0000');
  const deepLinkRepo = searchParams.get('repo');
  const [shareIdToHydrate, setShareIdToHydrate] = useState<string | null>(
    returnState ? null : shareId,
  );
  const [hydratedSearchRequest, setHydratedSearchRequest] = useState<TextUnitSearchRequest | null>(
    returnState?.searchRequest ?? null,
  );
  const hydratedWsIdRef = useRef<string | null>(returnState ? wsId : null);
  const persistedWsIdRef = useRef<string | null>(wsId);
  const pendingWsHydrationIdRef = useRef<string | null>(wsId);
  const lastPersistedSearchSignatureRef = useRef<string | null>(null);
  const [hydrationModal, setHydrationModal] = useState<{ title: string; body: string } | null>(
    null,
  );
  const currentUser = useUser();
  const stateSearchRequest = locationState?.workbenchSearch ?? null;
  const stateLocalePrompt = locationState?.localePrompt ?? false;
  const stateScrollTop =
    typeof locationState?.workbenchScrollTop === 'number' &&
    Number.isFinite(locationState.workbenchScrollTop)
      ? Math.max(0, locationState.workbenchScrollTop)
      : null;
  const stateRowId =
    typeof locationState?.workbenchRowId === 'string' ? locationState.workbenchRowId : null;
  const glossaryContext = locationState?.glossaryContext ?? null;
  const [pendingRestoreScrollTop, setPendingRestoreScrollTop] = useState<number | null>(
    returnState?.scrollTop ?? stateScrollTop,
  );
  const [pendingRestoreRowId, setPendingRestoreRowId] = useState<string | null>(
    returnState?.rowId ?? stateRowId,
  );
  const [pendingRestoreRowOffset, setPendingRestoreRowOffset] = useState<number | null>(
    returnState?.rowOffset ?? null,
  );
  const userLocales = currentUser.userLocales ?? [];
  const isLimitedTranslator = !currentUser.canTranslateAllLocales && userLocales.length > 0;
  const canEditLocale = useCallback(
    (locale: string) => canEditLocaleForUser(currentUser, locale),
    [currentUser],
  );

  const search = useWorkbenchSearch({
    initialSearchRequest: hydratedSearchRequest,
    initialResultSortField: returnState?.resultSortField,
    initialResultSortDirection: returnState?.resultSortDirection,
    canEditLocale,
  });
  const collections = useWorkbenchCollections();

  const clearShareIdFromUrl = useCallback(() => {
    const nextParams = new URLSearchParams(searchParams);
    if (!nextParams.has('shareId')) {
      return;
    }
    nextParams.delete('shareId');
    setSearchParams(nextParams, { replace: true });
  }, [searchParams, setSearchParams]);

  const clearWorkbenchSearchState = useCallback(() => {
    if (!isWorkbenchLocationState(location.state)) {
      return;
    }
    const rest = { ...location.state };
    delete rest.workbenchSearch;
    if ('localePrompt' in rest) {
      delete (rest as { localePrompt?: boolean }).localePrompt;
    }
    if ('workbenchScrollTop' in rest) {
      delete (rest as { workbenchScrollTop?: number | null }).workbenchScrollTop;
    }
    if ('workbenchRowId' in rest) {
      delete (rest as { workbenchRowId?: string | null }).workbenchRowId;
    }
    void navigate(location.pathname + location.search, { replace: true, state: rest });
  }, [location.pathname, location.search, location.state, navigate]);

  useEffect(() => {
    if (!shareId || returnState) {
      return;
    }
    setShareIdToHydrate(shareId);
  }, [returnState, shareId]);

  useEffect(() => {
    if (wsId) {
      persistedWsIdRef.current = wsId;
    }
  }, [wsId]);

  useEffect(() => {
    if (shareId || deepLinkTmId || stateSearchRequest || hasLegacyWorkbenchLink || !wsId) {
      return;
    }
    pendingWsHydrationIdRef.current = wsId;
    if (hydratedWsIdRef.current === wsId) {
      return;
    }
    hydratedWsIdRef.current = wsId;
    const savedSearch = loadWorkbenchSessionSearch(wsId);
    if (!savedSearch) {
      pendingWsHydrationIdRef.current = null;
      return;
    }
    setShareIdToHydrate(null);
    setHydrationModal(null);
    setHydratedSearchRequest(savedSearch);
  }, [deepLinkTmId, hasLegacyWorkbenchLink, shareId, stateSearchRequest, wsId]);

  // Support direct link via query params (works with cmd/shift click).
  useEffect(() => {
    if (!deepLinkTmId || returnState) return;
    setHydratedSearchRequest({
      searchAttribute: 'tmTextUnitIds',
      searchType: 'exact',
      searchText: deepLinkTmId,
      localeTags: deepLinkLocaleTags,
      repositoryIds: deepLinkRepo ? [Number(deepLinkRepo)] : [],
    });
  }, [deepLinkLocaleKey, deepLinkLocaleTags, deepLinkRepo, deepLinkTmId, returnState]);

  useEffect(() => {
    if (!stateSearchRequest || returnState) {
      return;
    }
    setShareIdToHydrate(null);
    setHydrationModal(
      stateLocalePrompt
        ? {
            title: localePromptTitle,
            body: localePromptBody,
          }
        : null,
    );
    setHydratedSearchRequest(stateSearchRequest);
    clearWorkbenchSearchState();
  }, [clearWorkbenchSearchState, returnState, stateLocalePrompt, stateSearchRequest]);

  useEffect(() => {
    if (stateScrollTop === null && stateRowId === null) {
      return;
    }
    setPendingRestoreScrollTop(stateScrollTop);
    setPendingRestoreRowId(stateRowId);
  }, [stateRowId, stateScrollTop]);

  useEffect(() => {
    if (!shareIdToHydrate) {
      return;
    }
    setHydrationModal(null);
    let cancelled = false;
    loadWorkbenchShare(shareIdToHydrate)
      .then((payload) => {
        if (cancelled) {
          return;
        }
        const nextRequest = payload.searchRequest;
        if (!nextRequest.sourceOnly && payload.localeFocus === 'ASK_RECIPIENT') {
          setHydrationModal({
            title: localePromptTitle,
            body: localePromptBody,
          });
        } else {
          setHydrationModal(null);
        }
        setHydratedSearchRequest(nextRequest);
      })
      .catch((error: unknown) => {
        if (cancelled) {
          return;
        }
        const message = error instanceof Error ? error.message : 'Failed to load share link.';
        setHydrationModal({ title: 'Could not load share link', body: message });
      })
      .finally(() => {
        if (cancelled) {
          return;
        }
        clearShareIdFromUrl();
      });
    return () => {
      cancelled = true;
    };
  }, [clearShareIdFromUrl, shareIdToHydrate]);

  useEffect(() => {
    if (!search.hasHydratedSearch) {
      return;
    }
    const currentWsId = searchParams.get(WORKBENCH_SESSION_QUERY_KEY);
    const pendingWsId = pendingWsHydrationIdRef.current;

    if (pendingWsId) {
      const hydratedSignature = hydratedSearchRequest
        ? serializeSearchRequest(hydratedSearchRequest)
        : null;
      const activeSignature = search.activeSearchRequest
        ? serializeSearchRequest(search.activeSearchRequest)
        : null;
      const isHydratedTargetReady =
        pendingWsId === currentWsId &&
        hydratedSignature !== null &&
        activeSignature === hydratedSignature;
      if (!isHydratedTargetReady) {
        return;
      }
      pendingWsHydrationIdRef.current = null;
      persistedWsIdRef.current = pendingWsId;
    }

    if (!search.activeSearchRequest) {
      lastPersistedSearchSignatureRef.current = null;
      persistedWsIdRef.current = currentWsId;
      return;
    }

    const signature = serializeSearchRequest(search.activeSearchRequest);
    const nextWsId = saveWorkbenchSessionSearch(
      search.activeSearchRequest,
      persistedWsIdRef.current ?? currentWsId,
    );
    persistedWsIdRef.current = nextWsId;

    const returnStateChanged =
      returnState &&
      (returnState.resultSortField !== search.resultSortField ||
        returnState.resultSortDirection !== search.resultSortDirection ||
        !returnState.searchRequest ||
        serializeSearchRequest(returnState.searchRequest) !== signature);

    if (
      lastPersistedSearchSignatureRef.current === signature &&
      currentWsId === nextWsId &&
      !returnStateChanged
    ) {
      return;
    }
    lastPersistedSearchSignatureRef.current = signature;
    if (currentWsId === nextWsId && !returnStateChanged) {
      return;
    }
    const nextParams = new URLSearchParams(searchParams);
    nextParams.set(WORKBENCH_SESSION_QUERY_KEY, nextWsId);
    setSearchParams(nextParams, {
      replace: true,
      state: returnStateChanged
        ? {
            ...locationState,
            workbenchReturn: {
              ...returnState,
              searchRequest: search.activeSearchRequest,
              resultSortField: search.resultSortField,
              resultSortDirection: search.resultSortDirection,
            },
          }
        : locationState,
    });
  }, [
    hydratedSearchRequest,
    locationState,
    returnState,
    search.activeSearchRequest,
    search.hasHydratedSearch,
    search.resultSortDirection,
    search.resultSortField,
    searchParams,
    setSearchParams,
  ]);

  const edits = useWorkbenchEdits({
    username: currentUser.username,
    apiRows: search.rows,
    canSearch: search.canSearch,
    activeSearchRequest: search.activeSearchRequest,
    canBypassIntegrityCheck: currentUser.role !== 'ROLE_TRANSLATOR',
  });
  const { clearWorksetEdits } = edits;
  const { refetchSearch, resetSearch } = search;

  const detailLinkHash = useMemo(
    () =>
      buildWorkbenchDetailHash(
        search.activeSearchRequest,
        search.resultSortField,
        search.resultSortDirection,
      ),
    [search.activeSearchRequest, search.resultSortField, search.resultSortDirection],
  );

  const handleOpenDetails = (row: WorkbenchRow, scrollTop: number, rowOffset: number) => {
    edits.requestNavigate(() => {
      const workbenchReturn: WorkbenchReturnState = {
        searchRequest: search.activeSearchRequest,
        resultSortField: search.resultSortField,
        resultSortDirection: search.resultSortDirection,
        rowId: row.id,
        scrollTop,
        rowOffset,
      };
      const workbenchUrl = location.pathname + location.search;
      // Save on the originating entry so browser Back and Forward restore it too.
      void navigate(workbenchUrl, {
        replace: true,
        state: { ...locationState, workbenchReturn },
      });
      void navigate(buildTextUnitDetailPath(row), {
        state: { from: '/workbench', workbenchUrl, workbenchReturn },
      });
    });
  };

  const activeCollectionIds = useMemo(() => {
    const entries = collections.activeCollection?.entries ?? [];
    return new Set(entries.map((entry) => entry.tmTextUnitId));
  }, [collections.activeCollection]);

  const activeCollectionCount = collections.activeCollection?.entries.length ?? 0;

  const repositoryIdByName = useMemo(
    () => new Map(search.repositories.map((repo) => [repo.name, repo.id])),
    [search.repositories],
  );
  useEffect(() => {
    if (returnState || shareId || deepLinkTmId || stateSearchRequest || !hasLegacyWorkbenchLink) {
      return;
    }

    const legacyLink = resolveLegacyWorkbenchLink(
      searchParams,
      repositoryIdByName,
      search.repositories.length,
    );
    if (legacyLink.status === 'none' || legacyLink.status === 'pending') {
      return;
    }

    if (legacyLink.status === 'error') {
      setHydrationModal({
        title: legacyWorkbenchLinkErrorTitle,
        body: legacyLink.message,
      });
      return;
    }

    const nextParams = legacyLink.nextSearchParams;
    const nextWsId = saveWorkbenchSessionSearch(legacyLink.request);
    nextParams.set(WORKBENCH_SESSION_QUERY_KEY, nextWsId);
    pendingWsHydrationIdRef.current = null;
    setShareIdToHydrate(null);
    setHydrationModal(null);
    setSearchParams(nextParams, { replace: true });
  }, [
    deepLinkTmId,
    hasLegacyWorkbenchLink,
    returnState,
    repositoryIdByName,
    search.repositories.length,
    searchParams,
    setSearchParams,
    shareId,
    stateSearchRequest,
  ]);

  const buildCollectionSearchRequest = useCallback(
    (collection: WorkbenchCollection): TextUnitSearchRequest | null => {
      const repoMap = new Map(search.repositories.map((repo) => [repo.id, repo]));
      const repoIds = new Set<number>();
      const localeSet = new Set<string>();

      collection.entries.forEach((entry) => {
        if (!entry.repositoryId) {
          return;
        }
        const repo = repoMap.get(entry.repositoryId);
        if (!repo) {
          return;
        }
        repoIds.add(repo.id);
        getNonRootRepositoryLocaleTags(repo).forEach((tag) => localeSet.add(tag));
      });

      const repositoryIds = Array.from(repoIds);
      const localeTags = Array.from(localeSet);
      const textUnitIds = Array.from(
        new Set(collection.entries.map((entry) => entry.tmTextUnitId)),
      );
      const worksetSize = clampWorksetSize(textUnitIds.length);

      if (!repositoryIds.length || !localeTags.length || !textUnitIds.length) {
        return null;
      }

      return {
        repositoryIds,
        localeTags: [],
        searchAttribute: 'tmTextUnitIds',
        searchType: 'exact',
        searchText: textUnitIds.join(','),
        limit: worksetSize,
        offset: 0,
      };
    },
    [search.repositories],
  );

  const handleAddToCollection = useCallback(
    (tmTextUnitId: number, repositoryId: number | null) => {
      collections.addToActiveCollection(tmTextUnitId, repositoryId);
    },
    [collections],
  );

  const handleAddAllToCollection = useCallback(() => {
    const entries = search.rows
      .map((row) => {
        const repositoryId = repositoryIdByName.get(row.repositoryName) ?? null;
        if (repositoryId === null) {
          return null;
        }
        return { tmTextUnitId: row.tmTextUnitId, repositoryId };
      })
      .filter((entry): entry is { tmTextUnitId: number; repositoryId: number } => entry !== null);
    if (!entries.length) {
      return;
    }
    collections.addEntriesToActiveCollection(entries);
  }, [collections, repositoryIdByName, search.rows]);

  const handleRemoveFromCollection = useCallback(
    (tmTextUnitId: number) => {
      collections.removeFromActiveCollection(tmTextUnitId);
    },
    [collections],
  );

  const handleOpenCollectionSearch = useCallback(
    (collectionId: string) => {
      const collection = collections.collections.find((item) => item.id === collectionId);
      if (!collection || collection.entries.length === 0) {
        return;
      }

      const request = buildCollectionSearchRequest(collection);
      if (!request) {
        setPendingCollectionOpenId(collectionId);
        return;
      }

      setPendingCollectionOpenId(null);
      void navigate('/workbench', { state: { workbenchSearch: request, localePrompt: true } });
    },
    [buildCollectionSearchRequest, collections.collections, navigate],
  );

  const handleShareCollection = useCallback(
    (collectionId: string): boolean => {
      const collection = collections.collections.find((item) => item.id === collectionId);
      if (!collection || collection.entries.length === 0) {
        return false;
      }
      const request = buildCollectionSearchRequest(collection);
      if (!request) {
        return false;
      }
      const pinnedIds = Array.from(new Set(collection.entries.map((entry) => entry.tmTextUnitId)));
      setShareOverrides({ searchRequest: request, pinnedIds, forceAskLocale: true });
      return true;
    },
    [buildCollectionSearchRequest, collections.collections],
  );

  const handleCreateReviewProjectFromCollection = useCallback(
    (collectionId: string) => {
      const collection = collections.collections.find((item) => item.id === collectionId);
      if (!collection || collection.entries.length === 0) {
        return;
      }
      const repoIds = Array.from(
        new Set(
          collection.entries
            .map((entry) => entry.repositoryId)
            .filter((id): id is number => id != null),
        ),
      );
      const tmIds = Array.from(new Set(collection.entries.map((entry) => entry.tmTextUnitId)));
      if (!repoIds.length || !tmIds.length) {
        return;
      }
      const defaultName = collection.name?.trim()?.length
        ? `Review · ${collection.name.trim()}`
        : 'Review project';
      const defaultDueDate = toLocalInput(new Date(Date.now() + 7 * 24 * 60 * 60 * 1000));
      void navigate('/review-projects/new', {
        state: {
          collectionId: collection.id,
          repositoryIds: repoIds,
          tmTextUnitIds: tmIds,
          collectionName: collection.name,
          defaultName,
          defaultDueDate,
          statusFilter: search.statusFilter === 'ALL' ? null : search.statusFilter,
        },
      });
    },
    [collections.collections, navigate, search.statusFilter],
  );

  const handleOpenAiTranslateFromCollection = useCallback(
    (collectionId: string) => {
      const collection = collections.collections.find((item) => item.id === collectionId);
      if (!collection || collection.entries.length === 0) {
        return;
      }

      const repoIds = Array.from(
        new Set(
          collection.entries
            .map((entry) => entry.repositoryId)
            .filter((id): id is number => id != null),
        ),
      );

      const params = new URLSearchParams({ collectionId: collection.id });
      if (repoIds.length === 1) {
        params.set('repositoryId', String(repoIds[0]));
      }

      void navigate(`/ai-translate?${params.toString()}`);
    },
    [collections.collections, navigate],
  );

  useEffect(() => {
    if (!pendingCollectionOpenId) {
      return;
    }
    const collection = collections.collections.find((item) => item.id === pendingCollectionOpenId);
    if (!collection) {
      setPendingCollectionOpenId(null);
      return;
    }
    const request = buildCollectionSearchRequest(collection);
    if (!request) {
      if (!search.isRepositoriesLoading) {
        setPendingCollectionOpenId(null);
      }
      return;
    }
    setPendingCollectionOpenId(null);
    void navigate('/workbench', { state: { workbenchSearch: request, localePrompt: true } });
  }, [
    buildCollectionSearchRequest,
    collections.collections,
    navigate,
    pendingCollectionOpenId,
    search.isRepositoriesLoading,
  ]);

  const handleRefreshWorkset = useCallback(() => {
    clearWorksetEdits();
    void refetchSearch();
  }, [clearWorksetEdits, refetchSearch]);

  const handleResetWorkbench = useCallback(() => {
    clearWorksetEdits();
    setHydrationModal(null);
    setHydratedSearchRequest(null);
    setShareIdToHydrate(null);
    hydratedWsIdRef.current = null;
    persistedWsIdRef.current = null;
    pendingWsHydrationIdRef.current = null;
    lastPersistedSearchSignatureRef.current = null;
    resetSearch();

    const nextParams = new URLSearchParams(searchParams);
    nextParams.delete('shareId');
    nextParams.delete('tmTextUnitId');
    nextParams.delete('locale');
    nextParams.delete('repo');
    nextParams.delete(WORKBENCH_SESSION_QUERY_KEY);
    if (nextParams.toString() !== searchParams.toString()) {
      setSearchParams(nextParams, { replace: true });
    }
  }, [clearWorksetEdits, resetSearch, searchParams, setSearchParams]);

  const headerDisabled = edits.editingRowId !== null;
  const hasSearched = search.activeSearchRequest !== null;
  return (
    <>
      <WorkbenchPageView
        isAdmin={currentUser.role === 'ROLE_ADMIN'}
        canManageTranslations={currentUser.role === 'ROLE_ADMIN' || currentUser.role === 'ROLE_PM'}
        hasSearched={hasSearched}
        worksetSize={search.worksetSize}
        onChangeWorksetSize={search.onChangeWorksetSize}
        resultSortField={search.resultSortField}
        onChangeResultSortField={search.onChangeResultSortField}
        resultSortDirection={search.resultSortDirection}
        onChangeResultSortDirection={search.onChangeResultSortDirection}
        editedRowIds={edits.editedRowIds}
        statusSavingRowIds={edits.statusSavingRowIds}
        diffModal={edits.diffModal}
        onShowDiff={edits.onShowDiff}
        onCloseDiff={edits.onCloseDiff}
        rows={search.rows}
        hasMoreResults={search.hasMoreResults}
        editingRowId={edits.editingRowId}
        editingValue={edits.editingValue}
        feedbackWidget={edits.feedbackWidget}
        canSaveEditing={edits.canSaveEditing}
        onStartEditing={edits.onStartEditing}
        onCancelEditing={edits.onCancelEditing}
        onSaveEditing={edits.onSaveEditing}
        onChangeEditingValue={edits.onChangeEditingValue}
        onChangeStatus={edits.onChangeStatus}
        statusOptions={statusOptions}
        headerDisabled={headerDisabled}
        isSaving={edits.isSaving}
        saveErrorMessage={edits.bulkActionErrorMessage ?? edits.saveErrorMessage}
        showValidationDialog={edits.pendingValidationSave !== null}
        validationDialogTitle={edits.pendingValidationSave?.title ?? ''}
        validationDialogBody={edits.pendingValidationSave?.body ?? ''}
        validationDialogFailureDetail={edits.pendingValidationSave?.failureDetail ?? null}
        validationDialogReportMessage={edits.pendingValidationSave?.reportMessage ?? null}
        validationDialogReportHtml={edits.pendingValidationSave?.reportHtml ?? null}
        validationDialogCanBypass={edits.pendingValidationSave?.canBypass === true}
        validationDialogCanRetry={edits.pendingValidationSave?.canRetry === true}
        onConfirmValidationSave={edits.confirmValidationSave}
        onRetryValidationSave={edits.retryValidationSave}
        onDismissValidationDialog={edits.dismissValidationSave}
        showDiscardDialog={edits.showDiscardDialog}
        onConfirmDiscardEditing={edits.confirmDiscardEditing}
        onDismissDiscardEditing={edits.dismissDiscardEditing}
        onOpenDetails={handleOpenDetails}
        detailLinkHash={detailLinkHash}
        translationInputRef={edits.translationInputRef}
        registerRowRef={edits.registerRowRef}
        searchAttribute={search.searchAttribute}
        searchType={search.searchType}
        searchInputValue={search.searchInputValue}
        onChangeSearchAttribute={search.onChangeSearchAttribute}
        onChangeSearchType={search.onChangeSearchType}
        onChangeSearchInput={search.onChangeSearchInput}
        textSearchOperator={search.textSearchOperator}
        textSearchConditions={search.textSearchConditions}
        onChangeTextSearchOperator={search.onChangeTextSearchOperator}
        onChangeTextSearchCondition={search.onChangeTextSearchCondition}
        onAddTextSearchCondition={search.onAddTextSearchCondition}
        onRemoveTextSearchCondition={search.onRemoveTextSearchCondition}
        onSubmitSearch={search.onSubmitSearch}
        onRefreshWorkset={handleRefreshWorkset}
        onResetWorkbench={handleResetWorkbench}
        bulkActionRowCount={edits.bulkActionRowCount}
        isApplyingBulkAction={edits.isApplyingBulkAction}
        showBulkActionDialog={edits.pendingBulkAction !== null}
        bulkActionDialogTitle={
          edits.pendingBulkAction?.kind === 'status'
            ? 'Update loaded translations'
            : 'Delete loaded translations'
        }
        bulkActionDialogBody={
          edits.pendingBulkAction?.kind === 'status'
            ? `This updates the status for ${edits.pendingBulkAction.ids.length} loaded result${
                edits.pendingBulkAction.ids.length === 1 ? '' : 's'
              } to "${edits.pendingBulkAction.statusLabel}".`
            : edits.pendingBulkAction
              ? `This removes the current translation for ${edits.pendingBulkAction.ids.length} loaded result${
                  edits.pendingBulkAction.ids.length === 1 ? '' : 's'
                }. Translation history will be preserved.`
              : ''
        }
        bulkActionConfirmLabel={
          edits.pendingBulkAction?.kind === 'status'
            ? edits.isApplyingBulkAction
              ? 'Updating…'
              : 'Update all'
            : edits.isApplyingBulkAction
              ? 'Deleting…'
              : 'Delete all'
        }
        bulkActionConfirmVariant={edits.pendingBulkAction?.kind === 'status' ? 'primary' : 'danger'}
        bulkActionRequireText={edits.pendingBulkAction ? 'I understand' : undefined}
        bulkActionRequireTextLabel={
          edits.pendingBulkAction ? 'Type "I understand" to confirm.' : undefined
        }
        onRequestDeleteAll={edits.requestDeleteAll}
        onRequestBulkStatusChange={edits.requestBulkStatusChange}
        onConfirmBulkAction={edits.confirmBulkAction}
        onDismissBulkAction={edits.dismissBulkAction}
        repositoryOptions={search.repositoryOptions}
        selectedRepositoryIds={search.selectedRepositoryIds}
        onChangeRepositorySelection={search.onChangeRepositorySelection}
        isRepositoryLoading={search.isRepositoriesLoading}
        repositoryErrorMessage={search.repositoryErrorMessage}
        localeOptions={search.localeOptions}
        sourceOnly={search.sourceOnly}
        onSelectSource={search.onSelectSource}
        selectedLocaleTags={search.selectedLocaleTags}
        onChangeLocaleSelection={search.onChangeLocaleSelection}
        userLocales={userLocales}
        isLimitedTranslator={isLimitedTranslator}
        statusFilter={search.statusFilter}
        glossaryStatusFilter={search.glossaryStatusFilter}
        hasSelectedGlossaryRepository={search.hasSelectedGlossaryRepository}
        includeUsed={search.includeUsed}
        includeUnused={search.includeUnused}
        includeTranslate={search.includeTranslate}
        includeDoNotTranslate={search.includeDoNotTranslate}
        onChangeStatusFilter={search.onChangeStatusFilter}
        onChangeGlossaryStatusFilter={search.onChangeGlossaryStatusFilter}
        onChangeIncludeUsed={search.onChangeIncludeUsed}
        onChangeIncludeUnused={search.onChangeIncludeUnused}
        onChangeIncludeTranslate={search.onChangeIncludeTranslate}
        onChangeIncludeDoNotTranslate={search.onChangeIncludeDoNotTranslate}
        createdBefore={search.createdBefore}
        createdAfter={search.createdAfter}
        onChangeCreatedBefore={search.onChangeCreatedBefore}
        onChangeCreatedAfter={search.onChangeCreatedAfter}
        translationCreatedBefore={search.translationCreatedBefore}
        translationCreatedAfter={search.translationCreatedAfter}
        onChangeTranslationCreatedBefore={search.onChangeTranslationCreatedBefore}
        onChangeTranslationCreatedAfter={search.onChangeTranslationCreatedAfter}
        isSearchLoading={search.isSearchLoading}
        searchErrorMessage={search.searchErrorMessage}
        hydrationModal={hydrationModal}
        onDismissHydrationModal={() => setHydrationModal(null)}
        onRetrySearch={() => {
          void search.refetchSearch();
        }}
        canSearch={search.canSearch}
        activeSearchRequest={search.activeSearchRequest}
        repositories={search.repositories}
        collections={collections.collections}
        activeCollectionId={collections.activeCollectionId}
        activeCollectionName={collections.activeCollection?.name ?? null}
        activeCollectionCount={activeCollectionCount}
        onCreateCollection={collections.createCollection}
        onSelectCollection={collections.selectCollection}
        onRenameCollection={collections.renameCollection}
        onDeleteCollection={collections.deleteCollection}
        onClearCollection={collections.clearActiveCollection}
        onDeleteAllCollections={collections.deleteAllCollections}
        onAddAllToCollection={handleAddAllToCollection}
        onAddToCollection={handleAddToCollection}
        onRemoveFromCollection={handleRemoveFromCollection}
        activeCollectionIds={activeCollectionIds}
        glossaryContext={glossaryContext}
        onOpenCollectionSearch={handleOpenCollectionSearch}
        onShareCollection={handleShareCollection}
        onCreateReviewProject={handleCreateReviewProjectFromCollection}
        onOpenAiTranslate={handleOpenAiTranslateFromCollection}
        shareOverrides={shareOverrides}
        onPrepareShareOverrides={(overrides) => setShareOverrides(overrides)}
        restoreScrollTop={pendingRestoreScrollTop}
        restoreRowId={pendingRestoreRowId}
        restoreRowOffset={pendingRestoreRowOffset}
        onRestoreScrollConsumed={() => {
          setPendingRestoreScrollTop(null);
          setPendingRestoreRowId(null);
          setPendingRestoreRowOffset(null);
        }}
      />
    </>
  );
}
