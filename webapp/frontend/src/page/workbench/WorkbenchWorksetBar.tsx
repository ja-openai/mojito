import { type ReactNode, useEffect, useRef, useState } from 'react';

import {
  type FilterSection,
  MultiSectionFilterChip,
} from '../../components/filters/MultiSectionFilterChip';
import { NumericPresetDropdown } from '../../components/NumericPresetDropdown';
import type { VisibleTextMarksMode } from '../../components/VisibleTextEditor';
import { resultSizePresets } from './workbench-constants';
import type {
  WorkbenchCollection,
  WorkbenchResultSortDirection,
  WorkbenchResultSortField,
} from './workbench-types';

const resultSortFieldOptions = [
  { value: 'tmTextUnitId' as const, label: 'ID' },
  { value: 'source' as const, label: 'Source' },
  { value: 'translation' as const, label: 'Translation' },
  { value: 'sourceCreatedDate' as const, label: 'Created date' },
  { value: 'translationCreatedDate' as const, label: 'Translated date' },
  { value: 'assetPath' as const, label: 'Asset' },
  { value: 'comment' as const, label: 'Comment' },
];

const resultSortDirectionOptions = [
  { value: 'default' as const, label: 'Default' },
  { value: 'asc' as const, label: 'A to Z' },
  { value: 'desc' as const, label: 'Z to A' },
];

const marksModeOptions = [
  { value: 'auto' as const, label: 'Auto', helper: 'Show risky hidden characters.' },
  { value: 'all' as const, label: 'All', helper: 'Show all supported hidden characters.' },
  { value: 'off' as const, label: 'Off', helper: 'Hide hidden character markers.' },
];

const tokenDisplayOptions = [
  {
    value: 'on' as const,
    label: 'On',
    helper: 'Highlight placeholders, tags, and ICU markers.',
  },
  { value: 'off' as const, label: 'Off', helper: 'Render placeholder text without highlights.' },
];

const dateMetadataOptions = [
  { value: 'on' as const, label: 'On', helper: 'Show created and translated dates.' },
  { value: 'off' as const, label: 'Off', helper: 'Hide row date metadata.' },
];

const savedByOptions = [
  { value: 'on' as const, label: 'On', helper: 'Show who saved the translation.' },
  { value: 'off' as const, label: 'Off', helper: 'Hide who saved the translation.' },
];

type WorkbenchWorksetBarProps = {
  sourceOnly?: boolean;
  onChangeSourceOnly: (sourceOnly: boolean) => void;
  disabled: boolean;
  isAdmin: boolean;
  canManageTranslations: boolean;
  isSearchLoading: boolean;
  hasSearched: boolean;
  rowCount: number;
  hasMoreResults: boolean;
  worksetSize: number;
  onChangeWorksetSize: (value: number) => void;
  resultSortField: WorkbenchResultSortField;
  onChangeResultSortField: (value: WorkbenchResultSortField) => void;
  resultSortDirection: WorkbenchResultSortDirection;
  onChangeResultSortDirection: (value: WorkbenchResultSortDirection) => void;
  editedCount: number;
  onRefreshWorkset: () => void;
  onResetWorkbench: () => void;
  bulkActionRowCount: number;
  isApplyingBulkAction: boolean;
  onRequestDeleteAll: () => void;
  onRequestBulkStatusChange: (status: string) => void;
  showEditorDisplayOptions: boolean;
  marksMode: VisibleTextMarksMode;
  onChangeMarksMode: (mode: VisibleTextMarksMode) => void;
  showProtectedTokens: boolean;
  onChangeShowProtectedTokens: (show: boolean) => void;
  showDateMetadata: boolean;
  onChangeShowDateMetadata: (show: boolean) => void;
  showSavedBy: boolean;
  onChangeShowSavedBy: (show: boolean) => void;
  onOpenExportModal: () => void;
  onOpenImportModal: () => void;
  onPrepareSourceChanges?: () => void;
  onOpenShareModal: () => void;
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
  onOpenCollectionSearch: (id: string) => void;
  onShareCollection: (id: string) => boolean;
  onCreateReviewProject: (id: string) => void;
  onOpenAiTranslate: (id: string) => void;
};

export function WorkbenchWorksetBar({
  sourceOnly = false,
  onChangeSourceOnly,
  disabled,
  isAdmin,
  canManageTranslations,
  isSearchLoading,
  hasSearched,
  rowCount,
  hasMoreResults,
  worksetSize,
  onChangeWorksetSize,
  resultSortField,
  onChangeResultSortField,
  resultSortDirection,
  onChangeResultSortDirection,
  editedCount,
  onRefreshWorkset,
  onResetWorkbench,
  bulkActionRowCount,
  isApplyingBulkAction,
  onRequestDeleteAll,
  onRequestBulkStatusChange,
  showEditorDisplayOptions,
  marksMode,
  onChangeMarksMode,
  showProtectedTokens,
  onChangeShowProtectedTokens,
  showDateMetadata,
  onChangeShowDateMetadata,
  showSavedBy,
  onChangeShowSavedBy,
  onOpenExportModal,
  onOpenImportModal,
  onPrepareSourceChanges,
  onOpenShareModal,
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
  onOpenCollectionSearch,
  onShareCollection,
  onCreateReviewProject,
  onOpenAiTranslate,
}: WorkbenchWorksetBarProps) {
  const countLabel = hasMoreResults
    ? `Showing first ${worksetSize} results (more available)`
    : rowCount === 0
      ? 'No results'
      : `${rowCount} results`;
  const resultDropdownDisabled = disabled;
  const canRefresh = hasSearched && !disabled && !isSearchLoading;
  const canShare = hasSearched && canManageTranslations && !disabled;

  const parts: ReactNode[] = hasSearched
    ? [
        <ResultSizeDropdown
          key="count"
          disabled={resultDropdownDisabled}
          countLabel={countLabel}
          worksetSize={worksetSize}
          onChangeWorksetSize={onChangeWorksetSize}
        />,
      ]
    : [];

  if (hasSearched) {
    parts.push(
      <SortControls
        sourceOnly={sourceOnly}
        key="sort"
        disabled={disabled}
        resultSortField={resultSortField}
        onChangeResultSortField={onChangeResultSortField}
        resultSortDirection={resultSortDirection}
        onChangeResultSortDirection={onChangeResultSortDirection}
      />,
    );
  }

  if (editedCount > 0) {
    parts.push(
      <span key="edited" className="workbench-worksetbar__meta">
        Edited: {editedCount}
      </span>,
    );
  }

  if (hasSearched) {
    parts.push(
      <button
        key="refresh"
        type="button"
        className="workbench-worksetbar__button workbench-worksetbar__button--refresh"
        onClick={() => {
          if (canRefresh) {
            onRefreshWorkset();
          }
        }}
        disabled={!canRefresh}
      >
        Refresh
      </button>,
    );
  }

  if (hasSearched && (bulkActionRowCount > 0 || (isAdmin && onPrepareSourceChanges))) {
    parts.push(
      <BulkActionsDropdown
        sourceOnly={sourceOnly}
        key="bulk"
        disabled={disabled}
        isSearchLoading={isSearchLoading}
        isApplyingBulkAction={isApplyingBulkAction}
        bulkActionRowCount={bulkActionRowCount}
        canDeleteTranslations={canManageTranslations}
        onPrepareSourceChanges={isAdmin ? onPrepareSourceChanges : undefined}
        onRequestDeleteAll={onRequestDeleteAll}
        onRequestBulkStatusChange={onRequestBulkStatusChange}
      />,
    );
  }

  parts.push(
    <DisplayDropdown
      sourceOnly={sourceOnly}
      onChangeSourceOnly={onChangeSourceOnly}
      key="display"
      disabled={disabled}
      showEditorOptions={showEditorDisplayOptions}
      marksMode={marksMode}
      onChangeMarksMode={onChangeMarksMode}
      showProtectedTokens={showProtectedTokens}
      onChangeShowProtectedTokens={onChangeShowProtectedTokens}
      showDateMetadata={showDateMetadata}
      onChangeShowDateMetadata={onChangeShowDateMetadata}
      showSavedBy={showSavedBy}
      onChangeShowSavedBy={onChangeShowSavedBy}
    />,
  );

  parts.push(
    <button
      key="reset"
      type="button"
      className="workbench-worksetbar__button"
      onClick={() => {
        onResetWorkbench();
      }}
      disabled={disabled}
    >
      Reset
    </button>,
  );

  parts.push(
    <CollectionDropdown
      key="collections"
      disabled={disabled}
      isSearchLoading={isSearchLoading}
      hasSearched={hasSearched}
      rowCount={rowCount}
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
      onShareCollection={onShareCollection}
      canShareCollections={canManageTranslations}
      onCreateReviewProject={onCreateReviewProject}
      onOpenAiTranslate={onOpenAiTranslate}
    />,
  );

  if (isAdmin) {
    parts.push(
      <button
        key="import"
        type="button"
        className="workbench-worksetbar__button"
        onClick={onOpenImportModal}
        disabled={disabled}
      >
        Import
      </button>,
    );
  }

  if (hasSearched && canManageTranslations) {
    parts.push(
      <button
        key="export"
        type="button"
        className="workbench-worksetbar__button"
        onClick={onOpenExportModal}
        disabled={disabled}
      >
        Export
      </button>,
    );
  }

  if (hasSearched && canManageTranslations) {
    parts.push(<SearchShareButton key="share" onClick={onOpenShareModal} disabled={!canShare} />);
  }

  const content = parts.flatMap((part, index) =>
    index === 0
      ? [part]
      : [
          <span key={`sep-${index}`} className="workbench-worksetbar__sep" aria-hidden="true">
            ·
          </span>,
          part,
        ],
  );

  return (
    <div className="workbench-worksetbar">
      <div className="workbench-worksetbar__cluster">{content}</div>
    </div>
  );
}

function DisplayDropdown({
  sourceOnly = false,
  onChangeSourceOnly,
  disabled,
  showEditorOptions,
  marksMode,
  onChangeMarksMode,
  showProtectedTokens,
  onChangeShowProtectedTokens,
  showDateMetadata,
  onChangeShowDateMetadata,
  showSavedBy,
  onChangeShowSavedBy,
}: {
  sourceOnly?: boolean;
  onChangeSourceOnly: (sourceOnly: boolean) => void;
  disabled: boolean;
  showEditorOptions: boolean;
  marksMode: VisibleTextMarksMode;
  onChangeMarksMode: (mode: VisibleTextMarksMode) => void;
  showProtectedTokens: boolean;
  onChangeShowProtectedTokens: (show: boolean) => void;
  showDateMetadata: boolean;
  onChangeShowDateMetadata: (show: boolean) => void;
  showSavedBy: boolean;
  onChangeShowSavedBy: (show: boolean) => void;
}) {
  const tokenDisplayValue = showProtectedTokens ? 'on' : 'off';
  const dateMetadataValue = showDateMetadata ? 'on' : 'off';
  const sections: Array<FilterSection> = [
    {
      kind: 'radio',
      label: 'View',
      options: [
        { value: 'translations', label: 'Translations' },
        { value: 'sources', label: 'Sources' },
      ],
      value: sourceOnly ? 'sources' : 'translations',
      onChange: (value) => onChangeSourceOnly(value === 'sources'),
    },
  ];

  if (showEditorOptions) {
    sections.push(
      {
        kind: 'radio',
        label: 'Hidden characters',
        options: marksModeOptions,
        value: marksMode,
        onChange: (value) => onChangeMarksMode(value as VisibleTextMarksMode),
      },
      {
        kind: 'radio',
        label: 'Placeholder highlights',
        options: tokenDisplayOptions,
        value: tokenDisplayValue,
        onChange: (value) => onChangeShowProtectedTokens(value === 'on'),
      },
    );
  }

  if (!sourceOnly)
    sections.push({
      kind: 'radio',
      label: 'Dates',
      options: dateMetadataOptions,
      value: dateMetadataValue,
      onChange: (value) => onChangeShowDateMetadata(value === 'on'),
    });
  if (!sourceOnly)
    sections.push({
      kind: 'radio',
      label: 'Saved by',
      options: savedByOptions,
      value: showSavedBy ? 'on' : 'off',
      onChange: (value) => onChangeShowSavedBy(value === 'on'),
    });

  return (
    <MultiSectionFilterChip
      align="left"
      ariaLabel="Display options"
      className="workbench-worksetbar__displaychip"
      classNames={{
        button: 'workbench-worksetbar__sortbutton',
        panel: 'workbench-worksetbar__panel workbench-worksetbar__displaypanel',
      }}
      closeOnSelection
      disabled={disabled}
      summary={sourceOnly ? 'Display: Sources' : 'Display'}
      sections={sections}
    />
  );
}

function BulkActionsDropdown({
  sourceOnly = false,
  disabled,
  isSearchLoading,
  isApplyingBulkAction,
  bulkActionRowCount,
  canDeleteTranslations,
  onPrepareSourceChanges,
  onRequestDeleteAll,
  onRequestBulkStatusChange,
}: {
  sourceOnly?: boolean;
  disabled: boolean;
  isSearchLoading: boolean;
  isApplyingBulkAction: boolean;
  bulkActionRowCount: number;
  canDeleteTranslations: boolean;
  onPrepareSourceChanges?: () => void;
  onRequestDeleteAll: () => void;
  onRequestBulkStatusChange: (status: string) => void;
}) {
  const [isOpen, setIsOpen] = useState(false);
  const [isStatusMenuOpen, setIsStatusMenuOpen] = useState(false);
  const containerRef = useRef<HTMLDivElement | null>(null);
  const canAct = !disabled && !isSearchLoading && !isApplyingBulkAction;
  const canChangeTranslations = canAct && bulkActionRowCount > 0;
  const canOpen = canAct && (bulkActionRowCount > 0 || Boolean(onPrepareSourceChanges));

  useEffect(() => {
    if (!isOpen) {
      setIsStatusMenuOpen(false);
      return;
    }
    const handlePointerDown = (event: PointerEvent) => {
      if (!containerRef.current?.contains(event.target as Node)) {
        setIsOpen(false);
      }
    };
    window.addEventListener('pointerdown', handlePointerDown);
    return () => window.removeEventListener('pointerdown', handlePointerDown);
  }, [isOpen]);

  const requestStatusChange = (status: string) => {
    if (!canChangeTranslations) return;
    setIsStatusMenuOpen(false);
    setIsOpen(false);
    onRequestBulkStatusChange(status);
  };

  return (
    <div className="chip-dropdown" ref={containerRef}>
      <button
        type="button"
        className="workbench-worksetbar__countbutton"
        onClick={() => {
          if (canOpen) {
            setIsOpen((previous) => !previous);
          }
        }}
        aria-expanded={isOpen}
        disabled={!canOpen}
      >
        <span>{sourceOnly ? 'Bulk' : `Bulk: ${bulkActionRowCount}`}</span>
        <span className="chip-dropdown__chevron" aria-hidden="true" />
      </button>
      {isOpen ? (
        <div className="chip-dropdown__panel workbench-worksetbar__panel" role="menu">
          {!sourceOnly && (
            <div className="workbench-searchmode__section">
              <div className="workbench-searchmode__label">Loaded translations</div>
              <button
                type="button"
                className="workbench-worksetbar__button"
                onClick={() => setIsStatusMenuOpen((previous) => !previous)}
                disabled={!canChangeTranslations}
              >
                <span>Change status</span>
                <span className="chip-dropdown__chevron" aria-hidden="true" />
              </button>
              {isStatusMenuOpen ? (
                <div className="workbench-searchmode__section">
                  <button
                    type="button"
                    className="workbench-worksetbar__button"
                    onClick={() => requestStatusChange('Accepted')}
                  >
                    Accepted
                  </button>
                  <button
                    type="button"
                    className="workbench-worksetbar__button"
                    onClick={() => requestStatusChange('To review')}
                  >
                    To review
                  </button>
                  <button
                    type="button"
                    className="workbench-worksetbar__button"
                    onClick={() => requestStatusChange('To translate')}
                  >
                    To translate
                  </button>
                  <button
                    type="button"
                    className="workbench-worksetbar__button"
                    onClick={() => requestStatusChange('Rejected')}
                  >
                    Rejected
                  </button>
                </div>
              ) : null}
              {canDeleteTranslations ? (
                <button
                  type="button"
                  className="workbench-worksetbar__button"
                  onClick={() => {
                    setIsOpen(false);
                    onRequestDeleteAll();
                  }}
                  disabled={!canChangeTranslations}
                >
                  Delete loaded translations
                </button>
              ) : null}
            </div>
          )}
          {onPrepareSourceChanges ? (
            <div className="workbench-searchmode__section">
              <div className="workbench-searchmode__label">All matching sources</div>
              <button
                type="button"
                className="workbench-worksetbar__button"
                disabled={!canAct}
                onClick={() => {
                  setIsOpen(false);
                  onPrepareSourceChanges();
                }}
              >
                Prepare source changes
              </button>
            </div>
          ) : null}
        </div>
      ) : null}
    </div>
  );
}

function SortControls({
  sourceOnly = false,
  disabled,
  resultSortField,
  onChangeResultSortField,
  resultSortDirection,
  onChangeResultSortDirection,
}: {
  sourceOnly?: boolean;
  disabled: boolean;
  resultSortField: WorkbenchResultSortField;
  onChangeResultSortField: (value: WorkbenchResultSortField) => void;
  resultSortDirection: WorkbenchResultSortDirection;
  onChangeResultSortDirection: (value: WorkbenchResultSortDirection) => void;
}) {
  const resultSortFieldLabel =
    resultSortFieldOptions.find((option) => option.value === resultSortField)?.label ?? 'Source';
  const resultSortDirectionLabel =
    resultSortDirectionOptions.find((option) => option.value === resultSortDirection)?.label ??
    'Default';

  return (
    <MultiSectionFilterChip
      align="left"
      ariaLabel="Sort loaded results"
      className="workbench-worksetbar__sortchip"
      classNames={{
        button: 'workbench-worksetbar__sortbutton',
        panel: 'workbench-worksetbar__panel',
      }}
      disabled={disabled}
      summary={`Sort: ${resultSortFieldLabel} · ${resultSortDirectionLabel}`}
      sections={[
        {
          kind: 'radio',
          label: 'Sort by',
          options: sourceOnly
            ? resultSortFieldOptions.filter(
                (option) =>
                  option.value !== 'translation' && option.value !== 'translationCreatedDate',
              )
            : resultSortFieldOptions,
          value: resultSortField,
          onChange: (value) => onChangeResultSortField(value as WorkbenchResultSortField),
        },
        {
          kind: 'radio',
          label: 'Order',
          options: resultSortDirectionOptions,
          value: resultSortDirection,
          onChange: (value) => onChangeResultSortDirection(value as WorkbenchResultSortDirection),
        },
      ]}
    />
  );
}

function ResultSizeDropdown({
  disabled,
  countLabel,
  worksetSize,
  onChangeWorksetSize,
}: {
  disabled: boolean;
  countLabel: string;
  worksetSize: number;
  onChangeWorksetSize: (value: number) => void;
}) {
  const presetOptions = resultSizePresets.filter((option) => option.value >= worksetSize);
  return (
    <NumericPresetDropdown
      value={worksetSize}
      buttonLabel={countLabel}
      menuLabel="Result size limit"
      presetOptions={presetOptions}
      onChange={onChangeWorksetSize}
      disabled={disabled}
      className="workbench-worksetbar__count"
      buttonClassName="workbench-worksetbar__countbutton"
      panelClassName="workbench-worksetbar__panel"
      pillsClassName="workbench-filterchip__pills workbench-worksetbar__pills"
      optionClassName="workbench-datefilter__quick-chip"
      optionActiveClassName="is-active"
      customClassName="workbench-worksetcustom"
      customActiveClassName="is-active"
      customLabelClassName="workbench-worksetcustom__label"
      customInputClassName="workbench-worksetcustom__input"
      customButtonClassName="workbench-datefilter__quick-chip"
    />
  );
}

function CollectionDropdown({
  disabled,
  isSearchLoading,
  hasSearched,
  rowCount,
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
  onOpenCollectionSearch,
  onShareCollection,
  canShareCollections,
  onCreateReviewProject,
  onOpenAiTranslate,
}: {
  disabled: boolean;
  isSearchLoading: boolean;
  hasSearched: boolean;
  rowCount: number;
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
  onOpenCollectionSearch: (id: string) => void;
  onShareCollection: (id: string) => boolean;
  canShareCollections: boolean;
  onCreateReviewProject: (id: string) => void;
  onOpenAiTranslate: (id: string) => void;
}) {
  const [isOpen, setIsOpen] = useState(false);
  const [nameDraft, setNameDraft] = useState(activeCollectionName ?? '');
  const [isEditingName, setIsEditingName] = useState(false);
  const containerRef = useRef<HTMLDivElement | null>(null);
  const nameInputRef = useRef<HTMLInputElement | null>(null);

  const buttonLabel = activeCollectionName
    ? `${activeCollectionName} (${activeCollectionCount})`
    : 'None selected';
  const hasCollections = collections.length > 0;
  const hasActiveCollection = Boolean(activeCollectionId);
  const canClearIds = hasActiveCollection && activeCollectionCount > 0;
  const canAddAll = hasActiveCollection && hasSearched && !isSearchLoading && rowCount > 0;

  useEffect(() => {
    if (disabled && isOpen) {
      setIsOpen(false);
    }
  }, [disabled, isOpen]);

  useEffect(() => {
    if (!isOpen) {
      return;
    }
    const handlePointerDown = (event: PointerEvent) => {
      if (!containerRef.current?.contains(event.target as Node)) {
        setIsOpen(false);
      }
    };
    window.addEventListener('pointerdown', handlePointerDown);
    return () => window.removeEventListener('pointerdown', handlePointerDown);
  }, [isOpen]);

  useEffect(() => {
    setNameDraft(activeCollectionName ?? '');
  }, [activeCollectionName]);

  useEffect(() => {
    if (!isEditingName) {
      return;
    }
    queueMicrotask(() => {
      nameInputRef.current?.focus();
      nameInputRef.current?.select();
    });
  }, [isEditingName]);

  return (
    <div className="chip-dropdown workbench-worksetbar__collection" ref={containerRef}>
      <button
        type="button"
        className="workbench-worksetbar__countbutton"
        onClick={() => setIsOpen((previous) => !previous)}
        aria-expanded={isOpen}
        disabled={disabled}
      >
        <span>{`Collection: ${buttonLabel}`}</span>
        <span className="chip-dropdown__chevron" aria-hidden="true" />
      </button>
      {isOpen ? (
        <div className="chip-dropdown__panel workbench-worksetbar__panel" role="menu">
          <div className="workbench-searchmode__section">
            <div className="workbench-collections__section">
              <div className="workbench-collections__row workbench-collections__row--actions">
                <span className="workbench-collections__label">Collections</span>
                <div className="workbench-collections__actions">
                  <button
                    type="button"
                    className="workbench-worksetbar__button"
                    onClick={() => {
                      onSelectCollection(null);
                      setIsEditingName(false);
                    }}
                    disabled={disabled || !hasActiveCollection}
                    title="Deselect collection"
                  >
                    None
                  </button>
                  <button
                    type="button"
                    className="workbench-worksetbar__button"
                    onClick={() => {
                      onCreateCollection();
                      setNameDraft('');
                      setIsEditingName(true);
                    }}
                    disabled={disabled}
                    title="Create new collection"
                  >
                    New
                  </button>
                  <button
                    type="button"
                    className="workbench-worksetbar__button"
                    onClick={() => {
                      if (activeCollectionId) {
                        onDeleteCollection(activeCollectionId);
                        setIsEditingName(false);
                      }
                    }}
                    disabled={disabled || !hasActiveCollection}
                    title="Delete active collection"
                  >
                    Delete
                  </button>
                  <button
                    type="button"
                    className="workbench-worksetbar__button"
                    onClick={() => {
                      onDeleteAllCollections();
                      setNameDraft('');
                      setIsEditingName(false);
                    }}
                    disabled={disabled || !hasCollections}
                  >
                    Delete all
                  </button>
                </div>
              </div>
              <div className="workbench-collections__list">
                <div
                  role="button"
                  tabIndex={disabled ? -1 : 0}
                  className={`workbench-collections__item${
                    !hasActiveCollection ? ' is-active' : ''
                  }`}
                  onClick={() => {
                    if (disabled) {
                      return;
                    }
                    onSelectCollection(null);
                    setIsEditingName(false);
                  }}
                  onKeyDown={(event) => {
                    if (disabled) {
                      return;
                    }
                    if (event.key === 'Enter' || event.key === ' ') {
                      event.preventDefault();
                      onSelectCollection(null);
                      setIsEditingName(false);
                    }
                  }}
                >
                  <span className="workbench-collections__item-name">None</span>
                  <span className="workbench-collections__item-count">—</span>
                </div>
                {collections.length === 0 ? (
                  <div className="workbench-collections__empty hint">No collections yet</div>
                ) : (
                  collections.map((collection) => {
                    const isActive = collection.id === activeCollectionId;
                    const count = collection.entries.length;
                    const hasIds = count > 0;
                    const isEditingRow = isActive && isEditingName;
                    const showInput = isActive && isEditingName;
                    return (
                      <div
                        key={collection.id}
                        role="button"
                        tabIndex={disabled ? -1 : 0}
                        className={`workbench-collections__item${isActive ? ' is-active' : ''}`}
                        onClick={() => {
                          if (disabled) {
                            return;
                          }
                          onSelectCollection(collection.id);
                          setNameDraft(collection.name);
                          setIsEditingName(true);
                          queueMicrotask(() => {
                            nameInputRef.current?.focus();
                            nameInputRef.current?.select();
                          });
                        }}
                        onKeyDown={(event) => {
                          if (disabled) {
                            return;
                          }
                          if (event.key === 'Enter' || event.key === ' ') {
                            event.preventDefault();
                            onSelectCollection(collection.id);
                            setNameDraft(collection.name);
                            setIsEditingName(true);
                            queueMicrotask(() => {
                              nameInputRef.current?.focus();
                              nameInputRef.current?.select();
                            });
                          }
                        }}
                      >
                        {showInput ? (
                          <input
                            ref={nameInputRef}
                            className="workbench-collections__name-input"
                            type="text"
                            value={isEditingRow ? nameDraft : collection.name}
                            placeholder="Name this collection"
                            onFocus={() => setIsEditingName(true)}
                            maxLength={80}
                            onChange={(event) => setNameDraft(event.target.value.slice(0, 80))}
                            onBlur={() => {
                              setIsEditingName(false);
                              onRenameCollection(
                                collection.id,
                                nameDraft.trim() || collection.name,
                              );
                              setNameDraft(collection.name);
                            }}
                            onKeyDown={(event) => {
                              if (event.key === 'Enter') {
                                onRenameCollection(
                                  collection.id,
                                  nameDraft.trim() || collection.name,
                                );
                                setIsEditingName(false);
                              }
                              if (event.key === 'Escape') {
                                setNameDraft(collection.name);
                                setIsEditingName(false);
                                (event.target as HTMLInputElement).blur();
                              }
                            }}
                            disabled={disabled}
                          />
                        ) : (
                          <span className="workbench-collections__item-name">
                            {collection.name}
                          </span>
                        )}
                        <span className="workbench-collections__item-count">{count}</span>
                        <div className="workbench-collections__item-actions">
                          <button
                            type="button"
                            className="workbench-worksetbar__button"
                            onClick={(event) => {
                              event.stopPropagation();
                              onOpenCollectionSearch(collection.id);
                            }}
                            disabled={disabled || !hasIds}
                            title={
                              hasIds ? 'View these ids in the workbench' : 'Add ids before opening'
                            }
                          >
                            View
                          </button>
                          <button
                            type="button"
                            className="workbench-worksetbar__button"
                            onClick={(event) => {
                              event.stopPropagation();
                              onCreateReviewProject(collection.id);
                            }}
                            disabled={disabled || !hasIds}
                            title="Create review project from this collection"
                          >
                            Review
                          </button>
                          <button
                            type="button"
                            className="workbench-worksetbar__button"
                            onClick={(event) => {
                              event.stopPropagation();
                              onOpenAiTranslate(collection.id);
                            }}
                            disabled={disabled || !hasIds}
                            title="AI translate this collection"
                          >
                            AI Translate
                          </button>
                          {canShareCollections ? (
                            <button
                              type="button"
                              className="workbench-worksetbar__button"
                              onClick={(event) => {
                                event.stopPropagation();
                                const ok = onShareCollection(collection.id);
                                if (ok) {
                                  setIsOpen(false);
                                }
                              }}
                              disabled={disabled || !hasIds}
                              title="Share this collection"
                            >
                              Share
                            </button>
                          ) : null}
                        </div>
                      </div>
                    );
                  })
                )}
              </div>
            </div>
            <div className="workbench-collections__section">
              <div className="workbench-collections__row workbench-collections__row--actions">
                <span className="workbench-collections__label">Text unit ids</span>
                <div className="workbench-collections__actions">
                  <button
                    type="button"
                    className="workbench-worksetbar__button"
                    onClick={() => {
                      onClearCollection();
                    }}
                    disabled={disabled || !canClearIds}
                    title="Clear ids in the active collection"
                  >
                    Clear ids
                  </button>
                  <button
                    type="button"
                    className="workbench-worksetbar__button"
                    onClick={() => {
                      onAddAllToCollection();
                    }}
                    disabled={disabled || !canAddAll}
                    title="Add all ids from the current search results"
                  >
                    Add all in search
                  </button>
                </div>
              </div>
            </div>
          </div>
        </div>
      ) : null}
    </div>
  );
}

function SearchShareButton({ onClick, disabled }: { onClick: () => void; disabled: boolean }) {
  return (
    <button type="button" className="workbench-share-button" onClick={onClick} disabled={disabled}>
      Share
    </button>
  );
}
