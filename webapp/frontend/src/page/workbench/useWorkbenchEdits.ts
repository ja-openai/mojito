import type { InfiniteData } from '@tanstack/react-query';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import {
  type MutableRefObject,
  useCallback,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from 'react';

import {
  type ApiTextUnit,
  deleteTextUnitCurrentVariants,
  saveTextUnit,
  type SaveTextUnitRequest,
  type TextUnitSearchRequest,
  updateTextUnitCurrentVariantsStatus,
} from '../../api/text-units';
import { isMf2Message } from '../../components/mf2/messageFormat';
import { mf2TranslationErrorCount } from '../../components/mf2/translationValidation';
import type { TranslationEditorHandle } from '../../components/TranslationEditorHandle';
import {
  type TextUnitFeedbackWidget,
  useTextUnitReviewFeedback,
} from '../../hooks/useTextUnitReviewFeedback';
import {
  buildIntegrityCheckErrorReport,
  checkTextUnitIntegrityWithRetry,
  INTEGRITY_CHECK_FAILURE_MESSAGE,
  INTEGRITY_CHECK_UNAVAILABLE_MESSAGE,
  INTEGRITY_CHECK_UNAVAILABLE_TITLE,
} from '../../utils/integrityCheck';
import { buildTextUnitDetailUrl } from '../../utils/textUnitDetailUrl';
import { formatStatus, mapUiStatusToApi, updateInfiniteData } from './workbench-helpers';
import type { WorkbenchRow } from './workbench-types';

type WorkbenchSearchSnapshot = Array<
  [readonly unknown[], InfiniteData<ApiTextUnit[], number> | undefined]
>;

type SaveTextUnitMutationVars = SaveTextUnitRequest & {
  // Extra identifiers for optimistic UI / workset tracking; not sent to the backend.
  __targetLocale?: string;
  __rowId?: string;
};

type WorksetEditEntry = {
  hasSavedChange: boolean;
  baselineVariantId: number | null;
  savedVariantId: number | null;
  baselineCurrentVariantId: number | null;
  savedCurrentVariantId: number | null;
  baselineTarget: string | null;
  baselineStatusLabel: string;
  latestTarget: string | null;
  latestStatusLabel: string;
  updatedAt: number;
};

type PendingBulkAction =
  | { kind: 'delete'; ids: number[] }
  | { kind: 'status'; ids: number[]; statusLabel: string };

type PendingDiscardAction =
  | { kind: 'edit'; rowId: string; translation: string | null }
  | { kind: 'navigate'; onContinue: () => void };

type Params = {
  username: string;
  apiRows: WorkbenchRow[];
  canSearch: boolean;
  activeSearchRequest: TextUnitSearchRequest | null;
  canBypassIntegrityCheck: boolean;
};

type UseWorkbenchEditsResult = {
  editingRowId: string | null;
  editingValue: string;
  feedbackWidget: TextUnitFeedbackWidget | null;
  canSaveEditing: boolean;
  editedRowIds: Set<string>;
  statusSavingRowIds: Set<string>;
  diffModal: {
    rowId: string;
    textUnitName: string;
    repositoryName: string;
    assetPath: string | null;
    locale: string;
    baselineTarget: string | null;
    latestTarget: string | null;
    baselineStatusLabel: string;
    latestStatusLabel: string;
    baselineVariantId: number | null;
    savedVariantId: number | null;
    baselineCurrentVariantId: number | null;
    savedCurrentVariantId: number | null;
  } | null;
  onShowDiff: (rowId: string) => void;
  onCloseDiff: () => void;
  onStartEditing: (rowId: string, translation: string | null) => void;
  onCancelEditing: () => void;
  onSaveEditing: () => void;
  onChangeEditingValue: (value: string) => void;
  onChangeStatus: (rowId: string, status: string) => void;
  translationInputRef: MutableRefObject<TranslationEditorHandle | null>;
  registerRowRef: (rowId: string, element: HTMLDivElement | null) => void;
  isSaving: boolean;
  isApplyingBulkAction: boolean;
  bulkActionRowCount: number;
  bulkActionErrorMessage: string | null;
  pendingBulkAction: PendingBulkAction | null;
  requestDeleteAll: () => void;
  requestBulkStatusChange: (statusLabel: string) => void;
  confirmBulkAction: () => void;
  dismissBulkAction: () => void;
  saveErrorMessage: string | null;
  pendingValidationSave: {
    request: SaveTextUnitMutationVars;
    title: string;
    body: string;
    failureDetail?: string | null;
    reportMessage?: string | null;
    reportHtml?: string | null;
    canBypass?: boolean;
    canRetry?: boolean;
  } | null;
  confirmValidationSave: () => void;
  retryValidationSave: () => void;
  dismissValidationSave: () => void;
  showDiscardDialog: boolean;
  requestNavigate: (onContinue: () => void) => void;
  confirmDiscardEditing: () => void;
  dismissDiscardEditing: () => void;
  clearWorksetEdits: () => void;
};

function rowHasMf2Errors(row: WorkbenchRow, target = row.translation ?? '') {
  if (!isMf2Message({ messageFormat: row.messageFormat, source: row.source })) {
    return false;
  }
  return (
    mf2TranslationErrorCount({
      locale: row.locale,
      source: row.source,
      target,
    }) > 0
  );
}

export function useWorkbenchEdits({
  username,
  apiRows,
  canSearch,
  activeSearchRequest,
  canBypassIntegrityCheck,
}: Params): UseWorkbenchEditsResult {
  const [editingRowId, setEditingRowId] = useState<string | null>(null);
  const [editingValue, setEditingValue] = useState('');
  const [editingInitialValue, setEditingInitialValue] = useState('');
  const [editingVariantId, setEditingVariantId] = useState<number | null>(null);
  const [isValidating, setIsValidating] = useState(false);
  const editingRow = apiRows.find((row) => row.id === editingRowId);
  const feedback = useTextUnitReviewFeedback({
    username,
    tmTextUnitId: editingRow?.tmTextUnitId ?? null,
    localeId: editingRow?.localeId ?? null,
    variantId: editingVariantId,
    baselineTarget: editingInitialValue,
    target: editingValue,
    enabled: editingRow?.canEdit === true,
  });
  const { decorateRequest, reset: resetFeedback } = feedback;
  const [pendingDiscardAction, setPendingDiscardAction] = useState<PendingDiscardAction | null>(
    null,
  );
  const [saveErrorMessage, setSaveErrorMessage] = useState<string | null>(null);
  const [bulkActionErrorMessage, setBulkActionErrorMessage] = useState<string | null>(null);
  const [pendingValidationSave, setPendingValidationSave] = useState<{
    request: SaveTextUnitMutationVars;
    title: string;
    body: string;
    failureDetail?: string | null;
    reportMessage?: string | null;
    reportHtml?: string | null;
    canBypass?: boolean;
    canRetry?: boolean;
  } | null>(null);
  const [pendingBulkAction, setPendingBulkAction] = useState<PendingBulkAction | null>(null);
  const [statusSavingRowIds, setStatusSavingRowIds] = useState<Set<string>>(() => new Set());
  const [worksetEdits, setWorksetEdits] = useState<Map<string, WorksetEditEntry>>(() => new Map());
  const [diffRowId, setDiffRowId] = useState<string | null>(null);
  const translationInputRef = useRef<TranslationEditorHandle>(null);
  const rowRefs = useRef<Record<string, HTMLDivElement | null>>({});
  const saveAttemptRef = useRef(0);
  const queryClient = useQueryClient();

  useLayoutEffect(() => {
    saveAttemptRef.current += 1;
    translationInputRef.current?.blur();
    setEditingRowId(null);
    setEditingValue('');
    setEditingInitialValue('');
    setEditingVariantId(null);
    setIsValidating(false);
    setPendingValidationSave(null);
    setPendingDiscardAction(null);
    setPendingBulkAction(null);
    setSaveErrorMessage(null);
    setBulkActionErrorMessage(null);
    setStatusSavingRowIds(new Set());
    setWorksetEdits(new Map());
    setDiffRowId(null);
    return () => {
      saveAttemptRef.current += 1;
    };
  }, [username]);

  // A refresh can remove edit access while validation is running. Keep the draft.
  useLayoutEffect(() => {
    if (editingRowId && !editingRow?.canEdit) {
      saveAttemptRef.current += 1;
      setIsValidating(false);
      setPendingValidationSave(null);
    }
  }, [editingRowId, editingRow?.canEdit]);

  const matchesMutationTarget = (
    item: ApiTextUnit,
    vars: { tmTextUnitId: number; localeId: number; __targetLocale?: string },
  ) => {
    if (item.tmTextUnitId !== vars.tmTextUnitId) {
      return false;
    }
    if (typeof item.localeId === 'number') {
      return item.localeId === vars.localeId;
    }
    return Boolean(vars.__targetLocale) && item.targetLocale === vars.__targetLocale;
  };

  const ensureBaselineEdit = useCallback((row: WorkbenchRow) => {
    setWorksetEdits((previous) => {
      if (previous.has(row.id)) {
        return previous;
      }

      const next = new Map(previous);
      const baselineVariantId = row.tmTextUnitVariantId ?? row.tmTextUnitCurrentVariantId ?? null;
      next.set(row.id, {
        hasSavedChange: false,
        baselineVariantId,
        savedVariantId: baselineVariantId,
        baselineCurrentVariantId: row.tmTextUnitCurrentVariantId ?? null,
        savedCurrentVariantId: row.tmTextUnitCurrentVariantId ?? null,
        baselineTarget: row.translation ?? null,
        baselineStatusLabel: row.status,
        latestTarget: row.translation ?? null,
        latestStatusLabel: row.status,
        updatedAt: Date.now(),
      });
      return next;
    });
  }, []);

  const saveTextUnitMutation = useMutation<
    ApiTextUnit,
    Error,
    SaveTextUnitMutationVars,
    { previous: WorkbenchSearchSnapshot }
  >({
    mutationFn: (variables) => {
      const { __targetLocale, __rowId, ...request } = variables;
      void __targetLocale;
      void __rowId;
      return saveTextUnit(request);
    },
    onMutate: async (variables) => {
      setSaveErrorMessage(null);

      await queryClient.cancelQueries({ queryKey: ['workbench-search'] });

      // Snapshot all cached workbench queries for rollback.
      const previous: WorkbenchSearchSnapshot = queryClient.getQueriesData<
        InfiniteData<ApiTextUnit[], number>
      >({ queryKey: ['workbench-search'] });

      queryClient.setQueriesData<InfiniteData<ApiTextUnit[], number>>(
        { queryKey: ['workbench-search'] },
        (data) =>
          updateInfiniteData(data, (item) => {
            if (!matchesMutationTarget(item, variables)) {
              return item;
            }

            return {
              ...item,
              target: variables.target,
              translationCreatedByUsername: null,
              targetComment: variables.targetComment ?? item.targetComment,
              status: variables.status ?? item.status,
              includedInLocalizedFile:
                typeof variables.includedInLocalizedFile === 'boolean'
                  ? variables.includedInLocalizedFile
                  : item.includedInLocalizedFile,
            };
          }),
      );

      return { previous };
    },
    onSuccess: (saved, variables) => {
      setSaveErrorMessage(null);
      const rowId = variables.__rowId;
      if (rowId) {
        const nextTarget = saved.target ?? variables.target ?? null;
        const nextStatusLabel = formatStatus(
          saved.status ?? variables.status ?? null,
          saved.includedInLocalizedFile ?? variables.includedInLocalizedFile,
        );
        const savedVariantId =
          saved.tmTextUnitVariantId ?? saved.tmTextUnitCurrentVariantId ?? null;
        const savedCurrentVariantId =
          saved.tmTextUnitCurrentVariantId ?? saved.tmTextUnitVariantId ?? null;
        setWorksetEdits((previous) => {
          const next = new Map(previous);
          const existing = next.get(rowId);
          if (existing) {
            next.set(rowId, {
              ...existing,
              hasSavedChange: true,
              savedVariantId,
              savedCurrentVariantId,
              latestTarget: nextTarget,
              latestStatusLabel: nextStatusLabel,
              updatedAt: Date.now(),
            });
          }
          return next;
        });
      }
      // Update any cached workbench result sets that contain this text unit.
      queryClient.setQueriesData<InfiniteData<ApiTextUnit[], number>>(
        { queryKey: ['workbench-search'] },
        (previous) =>
          updateInfiniteData(previous, (item) => {
            const sameId = item.tmTextUnitId === saved.tmTextUnitId;
            const sameLocale =
              typeof saved.localeId === 'number'
                ? item.localeId === saved.localeId
                : item.targetLocale === saved.targetLocale;

            if (!sameId || !sameLocale) {
              return item;
            }

            return {
              ...item,
              target: saved.target ?? item.target,
              translationCreatedByUsername: saved.translationCreatedByUsername ?? null,
              targetComment: saved.targetComment ?? item.targetComment,
              status: saved.status ?? item.status,
              includedInLocalizedFile:
                saved.includedInLocalizedFile ?? item.includedInLocalizedFile,
              tmTextUnitVariantId: saved.tmTextUnitVariantId ?? item.tmTextUnitVariantId,
              tmTextUnitCurrentVariantId:
                saved.tmTextUnitCurrentVariantId ??
                saved.tmTextUnitVariantId ??
                item.tmTextUnitCurrentVariantId,
              localeId: saved.localeId ?? item.localeId,
            };
          }),
      );
    },
    onError: (error, _variables, context) => {
      if (context?.previous) {
        for (const [key, data] of context.previous) {
          queryClient.setQueryData(key, data);
        }
      }
      const message =
        (error as { status?: number }).status === 403
          ? 'You cannot edit this locale.'
          : error.message;
      setSaveErrorMessage(message);
    },
  });

  const deletableCurrentVariantIds = useMemo(
    () =>
      Array.from(
        new Set(
          apiRows
            .filter((row) => row.canEdit && typeof row.tmTextUnitCurrentVariantId === 'number')
            .map((row) => row.tmTextUnitCurrentVariantId as number),
        ),
      ),
    [apiRows],
  );
  const hasMf2CurrentVariantRows = useMemo(
    () =>
      apiRows.some(
        (row) =>
          row.canEdit &&
          typeof row.tmTextUnitCurrentVariantId === 'number' &&
          isMf2Message({ messageFormat: row.messageFormat, source: row.source }),
      ),
    [apiRows],
  );

  const deleteAllMutation = useMutation<{ deletedCount: number }, Error, number[]>({
    mutationFn: (tmTextUnitCurrentVariantIds) =>
      deleteTextUnitCurrentVariants(tmTextUnitCurrentVariantIds),
    onMutate: async () => {
      setBulkActionErrorMessage(null);
      await queryClient.cancelQueries({ queryKey: ['workbench-search'] });
    },
    onSuccess: async () => {
      saveAttemptRef.current += 1;
      setPendingBulkAction(null);
      setEditingRowId(null);
      setEditingValue('');
      setEditingInitialValue('');
      setEditingVariantId(null);
      setPendingDiscardAction(null);
      setPendingValidationSave(null);
      setSaveErrorMessage(null);
      setStatusSavingRowIds(new Set());
      clearWorksetEdits();
      await queryClient.refetchQueries({ queryKey: ['workbench-search'], type: 'active' });
    },
    onError: (error) => {
      setBulkActionErrorMessage(error.message || 'Failed to delete loaded translations.');
    },
  });

  const updateAllStatusesMutation = useMutation<
    { updatedCount: number },
    Error,
    {
      tmTextUnitCurrentVariantIds: number[];
      status: NonNullable<SaveTextUnitRequest['status']>;
      includedInLocalizedFile: boolean;
    }
  >({
    mutationFn: ({ tmTextUnitCurrentVariantIds, status, includedInLocalizedFile }) =>
      updateTextUnitCurrentVariantsStatus(
        tmTextUnitCurrentVariantIds,
        status,
        includedInLocalizedFile,
      ),
    onMutate: async () => {
      setBulkActionErrorMessage(null);
      await queryClient.cancelQueries({ queryKey: ['workbench-search'] });
    },
    onSuccess: async () => {
      saveAttemptRef.current += 1;
      setPendingBulkAction(null);
      setEditingRowId(null);
      setEditingValue('');
      setEditingInitialValue('');
      setEditingVariantId(null);
      setPendingDiscardAction(null);
      setPendingValidationSave(null);
      setSaveErrorMessage(null);
      setStatusSavingRowIds(new Set());
      clearWorksetEdits();
      await queryClient.refetchQueries({ queryKey: ['workbench-search'], type: 'active' });
    },
    onError: (error) => {
      setBulkActionErrorMessage(error.message || 'Failed to update loaded translations.');
    },
  });

  const registerRowRef = useCallback((rowId: string, element: HTMLDivElement | null) => {
    if (!element) {
      delete rowRefs.current[rowId];
      return;
    }
    rowRefs.current[rowId] = element;
  }, []);

  const hasPendingWrites =
    saveTextUnitMutation.isPending ||
    statusSavingRowIds.size > 0 ||
    deleteAllMutation.isPending ||
    updateAllStatusesMutation.isPending;

  const handleStartEditing = useCallback(
    (rowId: string, translation: string | null) => {
      saveAttemptRef.current += 1;
      const nextValue = translation ?? '';
      setEditingRowId(rowId);
      setEditingValue(nextValue);
      setEditingInitialValue(nextValue);
      setEditingVariantId(apiRows.find((row) => row.id === rowId)?.tmTextUnitVariantId ?? null);
      resetFeedback();
      setSaveErrorMessage(null);
      setBulkActionErrorMessage(null);
      setPendingValidationSave(null);
      setPendingDiscardAction(null);
    },
    [apiRows, resetFeedback],
  );

  const handleCancelEditing = useCallback(() => {
    saveAttemptRef.current += 1;
    setIsValidating(false);
    translationInputRef.current?.blur();
    setEditingRowId(null);
    setEditingValue('');
    setEditingInitialValue('');
    setEditingVariantId(null);
    resetFeedback();
    setSaveErrorMessage(null);
    setBulkActionErrorMessage(null);
    setPendingValidationSave(null);
    setPendingDiscardAction(null);
  }, [resetFeedback]);

  const handleChangeEditingValue = useCallback(
    (value: string) => {
      if (!hasPendingWrites && !isValidating) setEditingValue(value);
    },
    [hasPendingWrites, isValidating],
  );

  const hasUnsavedChanges =
    editingRowId !== null && (editingValue !== editingInitialValue || feedback.dirty);
  const canSaveEditing = useMemo(() => {
    if (!editingRowId) {
      return false;
    }
    const row = apiRows.find((candidate) => candidate.id === editingRowId);
    if (!row || !row.canEdit) {
      return false;
    }
    return (
      editingValue !== editingInitialValue || row.status !== 'Accepted' || feedback.activeDirty
    );
  }, [apiRows, editingInitialValue, editingRowId, editingValue, feedback.activeDirty]);

  const handleRequestStartEditing = useCallback(
    (rowId: string, translation: string | null) => {
      if (hasPendingWrites || isValidating) return;
      const row = apiRows.find((candidate) => candidate.id === rowId);
      if (row && !row.canEdit) {
        setSaveErrorMessage('You cannot edit this locale.');
        return;
      }
      if (editingRowId && editingRowId !== rowId && hasUnsavedChanges) {
        setPendingDiscardAction({ kind: 'edit', rowId, translation });
        return;
      }

      handleStartEditing(rowId, translation);
    },
    [apiRows, editingRowId, hasUnsavedChanges, hasPendingWrites, isValidating, handleStartEditing],
  );

  const requestNavigate = useCallback(
    (onContinue: () => void) => {
      if (hasPendingWrites) {
        setSaveErrorMessage('Wait for the current save to finish before leaving.');
        return;
      }
      if (hasUnsavedChanges) {
        setPendingDiscardAction({ kind: 'navigate', onContinue });
        return;
      }
      handleCancelEditing();
      onContinue();
    },
    [handleCancelEditing, hasPendingWrites, hasUnsavedChanges],
  );

  const confirmDiscardEditing = useCallback(() => {
    if (!pendingDiscardAction) {
      return;
    }
    if (hasPendingWrites) {
      setSaveErrorMessage('Wait for the current save to finish before leaving.');
      return;
    }
    if (pendingDiscardAction.kind === 'edit') {
      handleStartEditing(pendingDiscardAction.rowId, pendingDiscardAction.translation);
    } else {
      handleCancelEditing();
      pendingDiscardAction.onContinue();
    }
  }, [pendingDiscardAction, hasPendingWrites, handleStartEditing, handleCancelEditing]);

  const dismissDiscardEditing = useCallback(() => {
    setPendingDiscardAction(null);
  }, []);

  const saveAfterValidation = useCallback(
    (request: SaveTextUnitMutationVars) => {
      setPendingValidationSave(null);
      setSaveErrorMessage(null);

      const attemptId = saveAttemptRef.current;
      void saveTextUnitMutation
        .mutateAsync(request)
        .then(() => {
          if (saveAttemptRef.current === attemptId) handleCancelEditing();
        })
        .catch(() => {
          // The mutation reports the error; keep the translation and feedback drafts for retry.
        });
    },
    [handleCancelEditing, saveTextUnitMutation],
  );

  const runIntegrityCheckAndSave = useCallback(
    (request: SaveTextUnitMutationVars, attemptId: number) => {
      setIsValidating(true);
      void checkTextUnitIntegrityWithRetry({
        tmTextUnitId: request.tmTextUnitId,
        localeId: request.localeId,
        content: request.target,
      })
        .then((result) => {
          if (saveAttemptRef.current !== attemptId) {
            return;
          }
          setIsValidating(false);
          if (result?.checkResult === false) {
            const failureDetail = result.failureDetail?.trim() || null;
            const report = buildIntegrityCheckErrorReport({
              url: buildTextUnitDetailUrl(request.tmTextUnitId, request.__targetLocale),
              suggestedTranslation: request.target.trim() || '(empty translation)',
              errorMessage: failureDetail ?? 'Unavailable',
            });
            setPendingValidationSave({
              request,
              title: 'Unable to save translation',
              body: INTEGRITY_CHECK_FAILURE_MESSAGE,
              failureDetail,
              reportMessage: report.reportMessage,
              reportHtml: report.reportHtml,
              canBypass: canBypassIntegrityCheck,
            });
            return;
          }
          saveAfterValidation(request);
        })
        .catch(() => {
          if (saveAttemptRef.current !== attemptId) {
            return;
          }
          setIsValidating(false);
          setPendingValidationSave({
            request,
            title: INTEGRITY_CHECK_UNAVAILABLE_TITLE,
            body: INTEGRITY_CHECK_UNAVAILABLE_MESSAGE,
            canRetry: true,
          });
        });
    },
    [canBypassIntegrityCheck, saveAfterValidation],
  );

  const confirmValidationSave = useCallback(() => {
    if (
      !pendingValidationSave ||
      pendingValidationSave.canRetry ||
      !pendingValidationSave.canBypass
    ) {
      return;
    }

    saveAfterValidation(pendingValidationSave.request);
  }, [pendingValidationSave, saveAfterValidation]);

  const retryValidationSave = useCallback(() => {
    if (!pendingValidationSave?.canRetry) {
      return;
    }

    const attemptId = (saveAttemptRef.current += 1);
    const request = pendingValidationSave.request;
    setPendingValidationSave(null);
    setSaveErrorMessage(null);
    runIntegrityCheckAndSave(request, attemptId);
  }, [pendingValidationSave, runIntegrityCheckAndSave]);

  const dismissValidationSave = useCallback(() => {
    setPendingValidationSave(null);
  }, []);

  const handleSaveEditing = useCallback(() => {
    if (!editingRowId || hasPendingWrites || isValidating) {
      return;
    }

    const attemptId = (saveAttemptRef.current += 1);

    const row = apiRows.find((candidate) => candidate.id === editingRowId);
    if (!row) {
      setSaveErrorMessage('Unable to save: row is no longer available.');
      return;
    }
    if (!row.canEdit) {
      setSaveErrorMessage('You cannot edit this locale.');
      return;
    }
    if (typeof row.localeId !== 'number') {
      setSaveErrorMessage('Unable to save: missing locale id.');
      return;
    }

    if (
      editingValue === editingInitialValue &&
      row.status === 'Accepted' &&
      !feedback.activeDirty
    ) {
      return;
    }
    if (rowHasMf2Errors(row, editingValue)) {
      setSaveErrorMessage('Fix the MF2 errors before accepting.');
      return;
    }

    setSaveErrorMessage(null);

    ensureBaselineEdit(row);

    const request: SaveTextUnitMutationVars = {
      ...decorateRequest({
        tmTextUnitId: row.tmTextUnitId,
        localeId: row.localeId,
        target: editingValue,
        status: 'APPROVED',
        includedInLocalizedFile: true,
      }),
      __targetLocale: row.locale,
      __rowId: row.id,
    };

    runIntegrityCheckAndSave(request, attemptId);
  }, [
    apiRows,
    editingInitialValue,
    editingRowId,
    editingValue,
    ensureBaselineEdit,
    runIntegrityCheckAndSave,
    decorateRequest,
    feedback.activeDirty,
    hasPendingWrites,
    isValidating,
  ]);

  const handleChangeStatus = useCallback(
    (rowId: string, status: string) => {
      const row = apiRows.find((candidate) => candidate.id === rowId);
      if (!row) {
        return;
      }
      if (!row.canEdit) {
        setSaveErrorMessage('You cannot edit this locale.');
        return;
      }
      if (typeof row.localeId !== 'number') {
        setSaveErrorMessage('Unable to update status: missing locale id.');
        return;
      }

      const target = row.translation ?? '';

      const statusUpdate = mapUiStatusToApi(status);
      if (!statusUpdate || !statusUpdate.status) {
        return;
      }
      if (statusUpdate.status === 'APPROVED' && rowHasMf2Errors(row, target)) {
        setSaveErrorMessage('Fix the MF2 errors before accepting.');
        return;
      }

      ensureBaselineEdit(row);

      // Status changes are edits too; keep edits tracked alongside the current dataset.
      setSaveErrorMessage(null);
      setStatusSavingRowIds((previous) => {
        const next = new Set(previous);
        next.add(rowId);
        return next;
      });

      void saveTextUnitMutation
        .mutateAsync({
          tmTextUnitId: row.tmTextUnitId,
          localeId: row.localeId,
          target,
          status: statusUpdate.status,
          includedInLocalizedFile: statusUpdate.includedInLocalizedFile,
          __targetLocale: row.locale,
          __rowId: row.id,
        })
        .catch(() => {
          // onError restores the previous status and reports the failure.
        })
        .finally(() => {
          setStatusSavingRowIds((previous) => {
            if (!previous.has(rowId)) {
              return previous;
            }
            const next = new Set(previous);
            next.delete(rowId);
            return next;
          });
        });
    },
    [apiRows, ensureBaselineEdit, saveTextUnitMutation],
  );

  useEffect(() => {
    if (!editingRowId) {
      return;
    }

    const rowElement = rowRefs.current[editingRowId];
    if (rowElement) {
      rowElement.scrollIntoView({ block: 'nearest' });
    }

    translationInputRef.current?.focus();
  }, [editingRowId]);

  const editedRowIds = useMemo(() => {
    const edited = new Set<string>();
    for (const [rowId, entry] of worksetEdits.entries()) {
      if (entry.hasSavedChange) {
        edited.add(rowId);
      }
    }
    return edited;
  }, [worksetEdits]);

  const clearWorksetEdits = useCallback(() => {
    setDiffRowId(null);
    setWorksetEdits(new Map());
  }, []);

  const requestDeleteAll = useCallback(() => {
    if (!deletableCurrentVariantIds.length) {
      return;
    }
    setBulkActionErrorMessage(null);
    setPendingBulkAction({ kind: 'delete', ids: deletableCurrentVariantIds });
  }, [deletableCurrentVariantIds]);

  const requestBulkStatusChange = useCallback(
    (statusLabel: string) => {
      if (!deletableCurrentVariantIds.length) {
        return;
      }
      if (!mapUiStatusToApi(statusLabel)?.status) {
        return;
      }
      if (mapUiStatusToApi(statusLabel)?.status === 'APPROVED' && hasMf2CurrentVariantRows) {
        setBulkActionErrorMessage(
          'Accept loaded MF2 translations individually so each row can be validated safely.',
        );
        return;
      }
      setBulkActionErrorMessage(null);
      setPendingBulkAction({
        kind: 'status',
        ids: deletableCurrentVariantIds,
        statusLabel,
      });
    },
    [deletableCurrentVariantIds, hasMf2CurrentVariantRows],
  );

  const confirmBulkAction = useCallback(() => {
    if (!pendingBulkAction) return;
    const eligible = new Set(deletableCurrentVariantIds);
    if (pendingBulkAction.ids.some((id) => !eligible.has(id))) {
      setPendingBulkAction(null);
      setBulkActionErrorMessage(
        'The editable translations changed. Review the results and try again.',
      );
      return;
    }

    if (pendingBulkAction.kind === 'delete') {
      deleteAllMutation.mutate(pendingBulkAction.ids);
      return;
    }

    const statusUpdate = mapUiStatusToApi(pendingBulkAction.statusLabel);
    if (!statusUpdate?.status) {
      setPendingBulkAction(null);
      return;
    }
    if (statusUpdate.status === 'APPROVED' && hasMf2CurrentVariantRows) {
      setPendingBulkAction(null);
      setBulkActionErrorMessage(
        'Accept loaded MF2 translations individually so each row can be validated safely.',
      );
      return;
    }

    updateAllStatusesMutation.mutate({
      tmTextUnitCurrentVariantIds: pendingBulkAction.ids,
      status: statusUpdate.status,
      includedInLocalizedFile: statusUpdate.includedInLocalizedFile,
    });
  }, [
    deleteAllMutation,
    deletableCurrentVariantIds,
    hasMf2CurrentVariantRows,
    pendingBulkAction,
    updateAllStatusesMutation,
  ]);

  const dismissBulkAction = useCallback(() => {
    setPendingBulkAction(null);
  }, []);

  useEffect(() => {
    if (canSearch) {
      return;
    }
    setEditingRowId(null);
    setEditingValue('');
    setEditingInitialValue('');
    setPendingDiscardAction(null);
    setPendingValidationSave(null);
    clearWorksetEdits();
  }, [canSearch, clearWorksetEdits]);

  // Whenever the applied search changes (new workset), clear edit markers.
  useEffect(() => {
    clearWorksetEdits();
  }, [activeSearchRequest, clearWorksetEdits]);

  const diffEntry = diffRowId ? worksetEdits.get(diffRowId) : null;
  const diffRow = diffRowId ? apiRows.find((row) => row.id === diffRowId) : null;
  const diffModal =
    diffEntry && diffRow
      ? {
          rowId: diffRow.id,
          textUnitName: diffRow.textUnitName,
          repositoryName: diffRow.repositoryName,
          assetPath: diffRow.assetPath,
          locale: diffRow.locale,
          baselineTarget: diffEntry.baselineTarget,
          latestTarget: diffEntry.latestTarget,
          baselineStatusLabel: diffEntry.baselineStatusLabel,
          latestStatusLabel: diffEntry.latestStatusLabel,
          baselineVariantId: diffEntry.baselineVariantId,
          savedVariantId: diffEntry.savedVariantId,
          baselineCurrentVariantId: diffEntry.baselineCurrentVariantId,
          savedCurrentVariantId: diffEntry.savedCurrentVariantId,
        }
      : null;

  return {
    editingRowId,
    editingValue,
    feedbackWidget: feedback.widget,
    canSaveEditing,
    editedRowIds,
    statusSavingRowIds,
    diffModal,
    onShowDiff: (rowId) => setDiffRowId(rowId),
    onCloseDiff: () => setDiffRowId(null),
    onStartEditing: handleRequestStartEditing,
    onCancelEditing: handleCancelEditing,
    onSaveEditing: handleSaveEditing,
    onChangeEditingValue: handleChangeEditingValue,
    onChangeStatus: handleChangeStatus,
    translationInputRef,
    registerRowRef,
    isSaving: saveTextUnitMutation.isPending || isValidating,
    isApplyingBulkAction: deleteAllMutation.isPending || updateAllStatusesMutation.isPending,
    bulkActionRowCount: deletableCurrentVariantIds.length,
    bulkActionErrorMessage,
    pendingBulkAction,
    requestDeleteAll,
    requestBulkStatusChange,
    confirmBulkAction,
    dismissBulkAction,
    saveErrorMessage,
    pendingValidationSave,
    confirmValidationSave,
    retryValidationSave,
    dismissValidationSave,
    showDiscardDialog: pendingDiscardAction !== null,
    requestNavigate,
    confirmDiscardEditing,
    dismissDiscardEditing,
    clearWorksetEdits,
  };
}
