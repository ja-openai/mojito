import '../../components/chip-dropdown.css';
import './workbench-page.css';

import { type MutableRefObject, useState } from 'react';

import type { ApiRepository } from '../../api/repositories';
import type { TextUnitSearchRequest } from '../../api/text-units';
import { ConfirmModal } from '../../components/ConfirmModal';
import { IntegrityCheckAlertModal } from '../../components/IntegrityCheckAlertModal';
import { Modal } from '../../components/Modal';
import type { TranslationEditorHandle } from '../../components/TranslationEditorHandle';
import type { VisibleTextMarksMode } from '../../components/VisibleTextEditor';
import type { TextUnitFeedbackWidget } from '../../hooks/useTextUnitReviewFeedback';
import { useVisibleTextEditorEnabled } from '../../hooks/useVisibleTextEditorEnabled';
import type { GlossaryWorkbenchContext } from '../../utils/glossaryWorkbench';
import type { LocaleSelectionOption } from '../../utils/localeSelection';
import type { RepositorySelectionOption } from '../../utils/repositorySelection';
import { SourceChangeBatchDialog } from '../source-change-bundles/SourceChangeBatchDialog';
import type {
  GlossaryStatusFilterValue,
  StatusFilterValue,
  WorkbenchCollection,
  WorkbenchDiffModalData,
  WorkbenchResultSortDirection,
  WorkbenchResultSortField,
  WorkbenchRow,
  WorkbenchShareOverrides,
  WorkbenchTextSearchCondition,
  WorkbenchTextSearchOperator,
} from './workbench-types';
import { DiffModal, WorkbenchBody } from './WorkbenchBody';
import { WorkbenchExportModal } from './WorkbenchExportModal';
import { WorkbenchHeader } from './WorkbenchHeader';
import { WorkbenchImportModal } from './WorkbenchImportModal';
import { WorkbenchShareModal } from './WorkbenchShareModal';
import { WorkbenchWorksetBar } from './WorkbenchWorksetBar';

type Props = {
  sourceOnly?: boolean;
  onSelectSource?: () => void;
  isAdmin: boolean;
  canManageTranslations: boolean;
  hasSearched: boolean;
  worksetSize: number;
  onChangeWorksetSize: (value: number) => void;
  resultSortField: WorkbenchResultSortField;
  onChangeResultSortField: (value: WorkbenchResultSortField) => void;
  resultSortDirection: WorkbenchResultSortDirection;
  onChangeResultSortDirection: (value: WorkbenchResultSortDirection) => void;
  editedRowIds: Set<string>;
  statusSavingRowIds: Set<string>;
  diffModal: WorkbenchDiffModalData | null;
  onShowDiff: (rowId: string) => void;
  onCloseDiff: () => void;
  rows: WorkbenchRow[];
  hasMoreResults: boolean;
  editingRowId: string | null;
  editingValue: string;
  feedbackWidget?: TextUnitFeedbackWidget | null;
  canSaveEditing: boolean;
  onStartEditing: (rowId: string, translation: string | null) => void;
  onCancelEditing: () => void;
  onSaveEditing: () => void;
  onChangeEditingValue: (value: string) => void;
  onChangeStatus: (rowId: string, status: string) => void;
  statusOptions: string[];
  headerDisabled: boolean;
  isSaving: boolean;
  saveErrorMessage: string | null;
  showValidationDialog: boolean;
  validationDialogTitle: string;
  validationDialogBody: string;
  validationDialogFailureDetail: string | null;
  validationDialogReportMessage: string | null;
  validationDialogReportHtml: string | null;
  validationDialogCanBypass: boolean;
  validationDialogCanRetry: boolean;
  onConfirmValidationSave: () => void;
  onRetryValidationSave: () => void;
  onDismissValidationDialog: () => void;
  showDiscardDialog: boolean;
  onConfirmDiscardEditing: () => void;
  onDismissDiscardEditing: () => void;
  translationInputRef: MutableRefObject<TranslationEditorHandle | null>;
  registerRowRef: (rowId: string, element: HTMLDivElement | null) => void;
  searchAttribute: WorkbenchTextSearchCondition['field'];
  searchType: WorkbenchTextSearchCondition['searchType'];
  searchInputValue: string;
  onChangeSearchAttribute: (value: WorkbenchTextSearchCondition['field']) => void;
  onChangeSearchType: (value: WorkbenchTextSearchCondition['searchType']) => void;
  onChangeSearchInput: (value: string) => void;
  textSearchOperator: WorkbenchTextSearchOperator;
  textSearchConditions: WorkbenchTextSearchCondition[];
  onChangeTextSearchOperator: (value: WorkbenchTextSearchOperator) => void;
  onChangeTextSearchCondition: (
    id: string,
    patch: Partial<Pick<WorkbenchTextSearchCondition, 'field' | 'searchType' | 'value'>>,
  ) => void;
  onAddTextSearchCondition: () => void;
  onRemoveTextSearchCondition: (id: string) => void;
  onSubmitSearch: () => void;
  onRefreshWorkset: () => void;
  onResetWorkbench: () => void;
  bulkActionRowCount: number;
  isApplyingBulkAction: boolean;
  showBulkActionDialog: boolean;
  bulkActionDialogTitle: string;
  bulkActionDialogBody: string;
  bulkActionConfirmLabel: string;
  bulkActionConfirmVariant: 'danger' | 'primary';
  bulkActionRequireText?: string;
  bulkActionRequireTextLabel?: string;
  onRequestDeleteAll: () => void;
  onRequestBulkStatusChange: (status: string) => void;
  onConfirmBulkAction: () => void;
  onDismissBulkAction: () => void;
  repositoryOptions: RepositorySelectionOption[];
  selectedRepositoryIds: number[];
  onChangeRepositorySelection: (next: number[]) => void;
  isRepositoryLoading: boolean;
  repositoryErrorMessage: string | null;
  localeOptions: LocaleSelectionOption[];
  selectedLocaleTags: string[];
  onChangeLocaleSelection: (next: string[]) => void;
  userLocales: string[];
  isLimitedTranslator: boolean;
  statusFilter: StatusFilterValue;
  glossaryStatusFilter: GlossaryStatusFilterValue;
  hasSelectedGlossaryRepository: boolean;
  includeUsed: boolean;
  includeUnused: boolean;
  includeTranslate: boolean;
  includeDoNotTranslate: boolean;
  onChangeStatusFilter: (value: StatusFilterValue) => void;
  onChangeGlossaryStatusFilter: (value: GlossaryStatusFilterValue) => void;
  onChangeIncludeUsed: (value: boolean) => void;
  onChangeIncludeUnused: (value: boolean) => void;
  onChangeIncludeTranslate: (value: boolean) => void;
  onChangeIncludeDoNotTranslate: (value: boolean) => void;
  createdBefore: string | null;
  createdAfter: string | null;
  onChangeCreatedBefore: (value: string | null) => void;
  onChangeCreatedAfter: (value: string | null) => void;
  translationCreatedBefore: string | null;
  translationCreatedAfter: string | null;
  onChangeTranslationCreatedBefore: (value: string | null) => void;
  onChangeTranslationCreatedAfter: (value: string | null) => void;
  isSearchLoading: boolean;
  searchErrorMessage: string | null;
  hydrationModal?: { title: string; body: string } | null;
  onDismissHydrationModal?: () => void;
  onRetrySearch: () => void;
  canSearch: boolean;
  activeSearchRequest: TextUnitSearchRequest | null;
  repositories: ApiRepository[];
  collections: WorkbenchCollection[];
  activeCollectionId: string | null;
  activeCollectionName: string | null;
  activeCollectionCount: number;
  onCreateCollection: (name?: string) => string | null;
  onSelectCollection: (id: string | null) => void;
  onRenameCollection: (id: string, name: string) => void;
  onDeleteCollection: (id: string) => void;
  onClearCollection: () => void;
  onDeleteAllCollections: () => void;
  onAddAllToCollection: () => void;
  onAddToCollection: (tmTextUnitId: number, repositoryId: number | null) => void;
  onRemoveFromCollection: (tmTextUnitId: number) => void;
  activeCollectionIds: Set<number>;
  glossaryContext: GlossaryWorkbenchContext | null;
  onOpenCollectionSearch: (id: string) => void;
  onShareCollection: (id: string) => boolean;
  onCreateReviewProject: (id: string) => void;
  onOpenAiTranslate: (id: string) => void;
  shareOverrides: WorkbenchShareOverrides | null;
  onPrepareShareOverrides: (overrides: WorkbenchShareOverrides | null) => void;
  restoreScrollTop: number | null;
  restoreRowId: string | null;
  restoreRowOffset: number | null;
  onRestoreScrollConsumed: () => void;
  onOpenDetails: (row: WorkbenchRow, scrollTop: number, rowOffset: number) => void;
  detailLinkHash: string;
};

function HydrationModal({
  data,
  onClose,
}: {
  data?: { title: string; body: string } | null;
  onClose?: () => void;
}) {
  if (!data) {
    return null;
  }
  return (
    <Modal open size="md" ariaLabel={data.title} onClose={onClose} closeOnBackdrop>
      <div className="modal__header">
        <div className="modal__title">{data.title}</div>
      </div>
      <div className="modal__body">{data.body}</div>
      <div className="modal__actions">
        <button type="button" className="modal__button modal__button--primary" onClick={onClose}>
          Got it
        </button>
      </div>
    </Modal>
  );
}

export function WorkbenchPageView({
  isAdmin,
  canManageTranslations,
  hasSearched,
  worksetSize,
  onChangeWorksetSize,
  resultSortField,
  onChangeResultSortField,
  resultSortDirection,
  onChangeResultSortDirection,
  editedRowIds,
  statusSavingRowIds,
  diffModal,
  onShowDiff,
  onCloseDiff,
  rows,
  hasMoreResults,
  editingRowId,
  editingValue,
  feedbackWidget,
  canSaveEditing,
  onStartEditing,
  onCancelEditing,
  onSaveEditing,
  onChangeEditingValue,
  onChangeStatus,
  statusOptions,
  headerDisabled,
  isSaving,
  saveErrorMessage,
  showValidationDialog,
  validationDialogTitle,
  validationDialogBody,
  validationDialogFailureDetail,
  validationDialogReportMessage,
  validationDialogReportHtml,
  validationDialogCanBypass,
  validationDialogCanRetry,
  onConfirmValidationSave,
  onRetryValidationSave,
  onDismissValidationDialog,
  showDiscardDialog,
  onConfirmDiscardEditing,
  onDismissDiscardEditing,
  translationInputRef,
  registerRowRef,
  searchAttribute,
  searchType,
  searchInputValue,
  onChangeSearchAttribute,
  onChangeSearchType,
  onChangeSearchInput,
  textSearchOperator,
  textSearchConditions,
  onChangeTextSearchOperator,
  onChangeTextSearchCondition,
  onAddTextSearchCondition,
  onRemoveTextSearchCondition,
  onSubmitSearch,
  onRefreshWorkset,
  onResetWorkbench,
  bulkActionRowCount,
  isApplyingBulkAction,
  showBulkActionDialog,
  bulkActionDialogTitle,
  bulkActionDialogBody,
  bulkActionConfirmLabel,
  bulkActionConfirmVariant,
  bulkActionRequireText,
  bulkActionRequireTextLabel,
  onRequestDeleteAll,
  onRequestBulkStatusChange,
  onConfirmBulkAction,
  onDismissBulkAction,
  repositoryOptions,
  selectedRepositoryIds,
  onChangeRepositorySelection,
  isRepositoryLoading,
  repositoryErrorMessage,
  localeOptions,
  selectedLocaleTags,
  sourceOnly = false,
  onSelectSource,
  onChangeLocaleSelection,
  userLocales,
  isLimitedTranslator,
  statusFilter,
  glossaryStatusFilter,
  hasSelectedGlossaryRepository,
  includeUsed,
  includeUnused,
  includeTranslate,
  includeDoNotTranslate,
  onChangeStatusFilter,
  onChangeGlossaryStatusFilter,
  onChangeIncludeUsed,
  onChangeIncludeUnused,
  onChangeIncludeTranslate,
  onChangeIncludeDoNotTranslate,
  createdBefore,
  createdAfter,
  onChangeCreatedBefore,
  onChangeCreatedAfter,
  translationCreatedBefore,
  translationCreatedAfter,
  onChangeTranslationCreatedBefore,
  onChangeTranslationCreatedAfter,
  isSearchLoading,
  searchErrorMessage,
  hydrationModal,
  onDismissHydrationModal,
  onRetrySearch,
  canSearch,
  activeSearchRequest,
  repositories,
  collections,
  activeCollectionId,
  activeCollectionName,
  activeCollectionCount,
  onCreateCollection,
  onSelectCollection,
  onRenameCollection,
  onDeleteCollection,
  onClearCollection,
  onDeleteAllCollections,
  onAddAllToCollection,
  onAddToCollection,
  onRemoveFromCollection,
  activeCollectionIds,
  glossaryContext,
  onOpenCollectionSearch,
  onShareCollection,
  onCreateReviewProject,
  onOpenAiTranslate,
  shareOverrides,
  onPrepareShareOverrides,
  restoreScrollTop,
  restoreRowId,
  restoreRowOffset,
  onRestoreScrollConsumed,
  onOpenDetails,
  detailLinkHash,
}: Props) {
  const [isShareModalOpen, setIsShareModalOpen] = useState(false);
  const [isExportModalOpen, setIsExportModalOpen] = useState(false);
  const [isImportModalOpen, setIsImportModalOpen] = useState(false);
  const [sourceChangeSearch, setSourceChangeSearch] = useState<TextUnitSearchRequest | null>(null);
  const isVisibleTextEditorEnabled = useVisibleTextEditorEnabled();
  const [translationMarksMode, setTranslationMarksMode] = useState<VisibleTextMarksMode>('auto');
  const [showProtectedTokens, setShowProtectedTokens] = useState(true);
  const [showDateMetadata, setShowDateMetadata] = useState(false);
  const [showSavedBy, setShowSavedBy] = useState(false);
  const editedCount = editedRowIds.size;
  const rowCount = rows.length;
  return (
    <div className="workbench-page">
      <WorkbenchHeader
        disabled={headerDisabled}
        worksetSize={worksetSize}
        onChangeWorksetSize={onChangeWorksetSize}
        repositoryOptions={repositoryOptions}
        selectedRepositoryIds={selectedRepositoryIds}
        onChangeRepositorySelection={onChangeRepositorySelection}
        isRepositoryLoading={isRepositoryLoading}
        localeOptions={localeOptions}
        sourceOnly={sourceOnly}
        selectedLocaleTags={selectedLocaleTags}
        onChangeLocaleSelection={onChangeLocaleSelection}
        userLocales={userLocales}
        isLimitedTranslator={isLimitedTranslator}
        searchAttribute={searchAttribute}
        searchType={searchType}
        searchInputValue={searchInputValue}
        onChangeSearchAttribute={onChangeSearchAttribute}
        onChangeSearchType={onChangeSearchType}
        onChangeSearchInput={onChangeSearchInput}
        textSearchOperator={textSearchOperator}
        textSearchConditions={textSearchConditions}
        onChangeTextSearchOperator={onChangeTextSearchOperator}
        onChangeTextSearchCondition={onChangeTextSearchCondition}
        onAddTextSearchCondition={onAddTextSearchCondition}
        onRemoveTextSearchCondition={onRemoveTextSearchCondition}
        onSubmitSearch={onSubmitSearch}
        statusFilter={statusFilter}
        glossaryStatusFilter={glossaryStatusFilter}
        hasSelectedGlossaryRepository={hasSelectedGlossaryRepository}
        includeUsed={includeUsed}
        includeUnused={includeUnused}
        includeTranslate={includeTranslate}
        includeDoNotTranslate={includeDoNotTranslate}
        onChangeStatusFilter={onChangeStatusFilter}
        onChangeGlossaryStatusFilter={onChangeGlossaryStatusFilter}
        onChangeIncludeUsed={onChangeIncludeUsed}
        onChangeIncludeUnused={onChangeIncludeUnused}
        onChangeIncludeTranslate={onChangeIncludeTranslate}
        onChangeIncludeDoNotTranslate={onChangeIncludeDoNotTranslate}
        createdBefore={createdBefore}
        createdAfter={createdAfter}
        onChangeCreatedBefore={onChangeCreatedBefore}
        onChangeCreatedAfter={onChangeCreatedAfter}
        translationCreatedBefore={translationCreatedBefore}
        translationCreatedAfter={translationCreatedAfter}
        onChangeTranslationCreatedBefore={onChangeTranslationCreatedBefore}
        onChangeTranslationCreatedAfter={onChangeTranslationCreatedAfter}
      />
      <WorkbenchWorksetBar
        sourceOnly={sourceOnly}
        onChangeSourceOnly={(nextSourceOnly) => {
          if (nextSourceOnly) {
            onSelectSource?.();
          } else {
            onChangeLocaleSelection(selectedLocaleTags);
          }
        }}
        disabled={headerDisabled}
        isAdmin={isAdmin}
        canManageTranslations={canManageTranslations}
        isSearchLoading={isSearchLoading}
        hasSearched={hasSearched}
        rowCount={rowCount}
        hasMoreResults={hasMoreResults}
        worksetSize={worksetSize}
        onChangeWorksetSize={onChangeWorksetSize}
        resultSortField={resultSortField}
        onChangeResultSortField={onChangeResultSortField}
        resultSortDirection={resultSortDirection}
        onChangeResultSortDirection={onChangeResultSortDirection}
        editedCount={editedCount}
        onRefreshWorkset={onRefreshWorkset}
        onResetWorkbench={onResetWorkbench}
        bulkActionRowCount={sourceOnly ? 0 : bulkActionRowCount}
        isApplyingBulkAction={isApplyingBulkAction}
        onRequestDeleteAll={onRequestDeleteAll}
        onRequestBulkStatusChange={onRequestBulkStatusChange}
        showEditorDisplayOptions={isVisibleTextEditorEnabled}
        marksMode={translationMarksMode}
        onChangeMarksMode={setTranslationMarksMode}
        showProtectedTokens={showProtectedTokens}
        onChangeShowProtectedTokens={setShowProtectedTokens}
        showDateMetadata={showDateMetadata}
        onChangeShowDateMetadata={setShowDateMetadata}
        showSavedBy={showSavedBy}
        onChangeShowSavedBy={setShowSavedBy}
        onOpenExportModal={() => setIsExportModalOpen(true)}
        onOpenImportModal={() => setIsImportModalOpen(true)}
        onPrepareSourceChanges={
          isAdmin && activeSearchRequest
            ? () => setSourceChangeSearch(structuredClone(activeSearchRequest))
            : undefined
        }
        collections={collections}
        activeCollectionId={activeCollectionId}
        activeCollectionName={activeCollectionName}
        activeCollectionCount={activeCollectionCount}
        onCreateCollection={onCreateCollection}
        onSelectCollection={onSelectCollection}
        onRenameCollection={onRenameCollection}
        onDeleteCollection={onDeleteCollection}
        onClearCollection={onClearCollection}
        onDeleteAllCollections={onDeleteAllCollections}
        onAddAllToCollection={onAddAllToCollection}
        onOpenCollectionSearch={onOpenCollectionSearch}
        onShareCollection={(id) => {
          const ok = onShareCollection(id);
          if (ok) {
            setIsShareModalOpen(true);
          }
          return ok;
        }}
        onCreateReviewProject={onCreateReviewProject}
        onOpenAiTranslate={onOpenAiTranslate}
        onOpenShareModal={() => {
          onPrepareShareOverrides(null);
          setIsShareModalOpen(true);
        }}
      />
      <WorkbenchBody
        sourceOnly={sourceOnly}
        rows={rows}
        editingRowId={editingRowId}
        editingValue={editingValue}
        feedbackWidget={feedbackWidget}
        editedRowIds={editedRowIds}
        statusSavingRowIds={statusSavingRowIds}
        onShowDiff={onShowDiff}
        onStartEditing={onStartEditing}
        onCancelEditing={onCancelEditing}
        onSaveEditing={onSaveEditing}
        canSaveEditing={canSaveEditing}
        onChangeEditingValue={onChangeEditingValue}
        onChangeStatus={onChangeStatus}
        statusOptions={statusOptions}
        translationInputRef={translationInputRef}
        registerRowRef={registerRowRef}
        isSaving={isSaving}
        saveErrorMessage={saveErrorMessage}
        isRepositoryLoading={isRepositoryLoading}
        repositoryErrorMessage={repositoryErrorMessage}
        canSearch={canSearch}
        isSearchLoading={isSearchLoading}
        searchErrorMessage={searchErrorMessage}
        onRetrySearch={onRetrySearch}
        hasSearched={hasSearched}
        activeSearchRequest={activeSearchRequest}
        repositories={repositories}
        onAddToCollection={onAddToCollection}
        onRemoveFromCollection={onRemoveFromCollection}
        activeCollectionIds={activeCollectionIds}
        activeCollectionName={activeCollectionName}
        glossaryContext={glossaryContext}
        restoreScrollTop={restoreScrollTop}
        restoreRowId={restoreRowId}
        restoreRowOffset={restoreRowOffset}
        onRestoreScrollConsumed={onRestoreScrollConsumed}
        onOpenDetails={onOpenDetails}
        detailLinkHash={detailLinkHash}
        isVisibleTextEditorEnabled={isVisibleTextEditorEnabled}
        translationMarksMode={translationMarksMode}
        showProtectedTokens={showProtectedTokens}
        showDateMetadata={showDateMetadata}
        showSavedBy={showSavedBy}
      />
      <HydrationModal data={hydrationModal} onClose={onDismissHydrationModal} />
      <ConfirmModal
        open={showBulkActionDialog}
        title={bulkActionDialogTitle}
        body={bulkActionDialogBody}
        confirmLabel={bulkActionConfirmLabel}
        cancelLabel="Cancel"
        confirmVariant={bulkActionConfirmVariant}
        requireText={bulkActionRequireText}
        requireTextLabel={bulkActionRequireTextLabel}
        onConfirm={onConfirmBulkAction}
        onCancel={onDismissBulkAction}
      />
      <IntegrityCheckAlertModal
        open={showValidationDialog}
        title={validationDialogTitle}
        body={validationDialogBody}
        failureDetail={validationDialogFailureDetail}
        reportMessage={validationDialogReportMessage}
        reportHtml={validationDialogReportHtml}
        primaryLabel={
          validationDialogCanRetry ? 'Try again' : validationDialogCanBypass ? 'Save anyway' : 'OK'
        }
        primaryVariant={validationDialogCanBypass ? 'danger' : 'primary'}
        onPrimary={
          validationDialogCanRetry
            ? onRetryValidationSave
            : validationDialogCanBypass
              ? onConfirmValidationSave
              : onDismissValidationDialog
        }
        secondaryLabel={
          validationDialogCanRetry
            ? 'Close'
            : validationDialogCanBypass
              ? 'Keep editing'
              : undefined
        }
        onSecondary={onDismissValidationDialog}
        onClose={onDismissValidationDialog}
      />
      <ConfirmModal
        open={showDiscardDialog}
        title="Unsaved translation"
        body="You have unsaved edits. Do you want to discard them?"
        confirmLabel="Discard & continue"
        cancelLabel="Keep editing"
        onConfirm={onConfirmDiscardEditing}
        onCancel={onDismissDiscardEditing}
      />
      <DiffModal data={diffModal} onClose={onCloseDiff} />
      {canManageTranslations ? (
        <WorkbenchShareModal
          open={isShareModalOpen}
          onClose={() => setIsShareModalOpen(false)}
          searchRequest={shareOverrides?.searchRequest ?? activeSearchRequest}
          rows={rows}
          availableLocales={selectedLocaleTags}
          overrides={shareOverrides ?? undefined}
        />
      ) : null}
      {canManageTranslations ? (
        <WorkbenchExportModal
          open={isExportModalOpen}
          onClose={() => setIsExportModalOpen(false)}
          activeSearchRequest={activeSearchRequest}
          repositories={repositories}
        />
      ) : null}
      {sourceChangeSearch && isAdmin && (
        <SourceChangeBatchDialog
          search={sourceChangeSearch}
          repositories={repositories}
          onClose={() => setSourceChangeSearch(null)}
        />
      )}
      <WorkbenchImportModal
        open={isImportModalOpen}
        onClose={() => setIsImportModalOpen(false)}
        onImported={() => {
          if (activeSearchRequest) {
            onRefreshWorkset();
          }
        }}
      />
    </div>
  );
}
