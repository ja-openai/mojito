import '../../components/chip-dropdown.css';
import './review-projects-page.css';

import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { type VirtualItem } from '@tanstack/react-virtual';
import { type MouseEvent, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link } from 'react-router-dom';

import {
  type ApiReviewProjectAssignedScope,
  type ApiReviewProjectStatus,
  type ApiReviewProjectTerminologyPhase,
  type ApiReviewProjectType,
  claimReviewProjectTranslatorAssignment,
  isTerminologyReviewProjectType,
  REVIEW_PROJECT_STATUS_LABELS,
  REVIEW_PROJECT_TERMINOLOGY_PHASE_LABELS,
  REVIEW_PROJECT_TYPE_LABELS,
  updateReviewProjectAssignment,
  updateReviewProjectRequestPmAssignment,
} from '../../api/review-projects';
import {
  fetchTeamLocalePools,
  fetchTeamPmPool,
  fetchTeamTranslators,
  fetchTeamUsersByRole,
} from '../../api/teams';
import {
  type FilterOption,
  MultiSectionFilterChip,
} from '../../components/filters/MultiSectionFilterChip';
import { LocaleMultiSelect, type LocaleOption } from '../../components/LocaleMultiSelect';
import { LocalePill } from '../../components/LocalePill';
import { Modal } from '../../components/Modal';
import { Pill } from '../../components/Pill';
import { SearchControl } from '../../components/SearchControl';
import { SingleSelectDropdown } from '../../components/SingleSelectDropdown';
import { getRowHeightPx } from '../../components/virtual/getRowHeightPx';
import { useMeasuredRowRefs } from '../../components/virtual/useMeasuredRowRefs';
import { useVirtualRows } from '../../components/virtual/useVirtualRows';
import { VirtualList } from '../../components/virtual/VirtualList';
import {
  REVIEW_PROJECT_REQUESTS_QUERY_KEY,
  REVIEW_PROJECTS_QUERY_KEY,
} from '../../hooks/useReviewProjects';
import { hasSameSet } from '../../utils/arraySelection';
import { getStandardDateQuickRanges } from '../../utils/dateQuickRanges';
import {
  formatLocalDateTime as formatDateTime,
  getLocalAndUtcDateTimeTooltip,
} from '../../utils/dateTime';
import { CONTAINS_SEARCH_HELPER, ILIKE_SEARCH_HELPER } from '../../utils/likeSearch';
import { useLocaleDisplayNameResolver } from '../../utils/localeDisplayNames';
import {
  type CompletionFilter,
  getCompletionState,
  getVisibleProjectsForRequest,
  type RequestStatusFilter,
} from './review-projects-filters';
import { REVIEW_PROJECTS_SESSION_QUERY_KEY } from './review-projects-session-state';

type FiltersProps = {
  localeOptions: LocaleOption[];
  selectedLocaleTags: string[];
  onLocaleChange: (value: string[]) => void;
  myLocaleTags?: string[];
  typeOptions: FilterOption<ApiReviewProjectType | 'all'>[];
  typeValue: ApiReviewProjectType | 'all';
  onTypeChange: (value: ApiReviewProjectType | 'all') => void;
  projectStatusOptions: FilterOption<ApiReviewProjectStatus | 'all'>[];
  projectStatusValue: ApiReviewProjectStatus | 'all';
  onProjectStatusChange: (value: ApiReviewProjectStatus | 'all') => void;
  requestStatusOptions: FilterOption<RequestStatusFilter>[];
  requestStatusValue: RequestStatusFilter;
  onRequestStatusChange: (value: RequestStatusFilter) => void;
  projectCompletionOptions: FilterOption<CompletionFilter>[];
  projectCompletionValue: CompletionFilter;
  onProjectCompletionChange: (value: CompletionFilter) => void;
  limitOptions: FilterOption<number>[];
  limitValue: number;
  onLimitChange: (value: number) => void;
  createdAfter: string | null;
  createdBefore: string | null;
  onChangeCreatedAfter: (value: string | null) => void;
  onChangeCreatedBefore: (value: string | null) => void;
  dueAfter: string | null;
  dueBefore: string | null;
  onChangeDueAfter: (value: string | null) => void;
  onChangeDueBefore: (value: string | null) => void;
  searchQuery: string;
  onSearchChange: (value: string) => void;
  searchField: 'name' | 'id' | 'requestId' | 'createdBy';
  onSearchFieldChange: (value: 'name' | 'id' | 'requestId' | 'createdBy') => void;
  searchType: 'contains' | 'exact' | 'ilike';
  onSearchTypeChange: (value: 'contains' | 'exact' | 'ilike') => void;
  creatorFilter: 'all' | 'mine';
  onCreatorFilterChange: (value: 'all' | 'mine') => void;
  assignedScope: ApiReviewProjectAssignedScope;
  onAssignedScopeChange: (value: ApiReviewProjectAssignedScope) => void;
  showTeamFilter: boolean;
  teamOptions: FilterOption<number>[];
  teamValues: number[];
  myTeamIds?: number[];
  onTeamChange: (values: number[]) => void;
};

export type ReviewProjectRow = {
  id: number;
  name: string;
  requestId: number | null;
  requestCreatedByUsername: string | null;
  teamId: number | null;
  teamName: string | null;
  assignedPmUserId: number | null;
  assignedPmUsername: string | null;
  assignedTranslatorUserId: number | null;
  assignedTranslatorUsername: string | null;
  type: ApiReviewProjectType;
  terminologyPhase: ApiReviewProjectTerminologyPhase | null;
  status: ApiReviewProjectStatus;
  localeTag: string | null;
  decidedCount: number;
  decidedWordCount: number;
  textUnitCount: number | null;
  wordCount: number | null;
  dueDate: string | null;
  closeReason?: string | null;
};

export type ReviewProjectsAdminControls = {
  enabled: boolean;
  canEditRequest: boolean;
  selectedProjectIds: number[];
  onToggleProjectSelection: (projectId: number) => void;
  onSetProjectSelection?: (projectIds: number[], selected: boolean) => void;
  onSelectAllVisible: () => void;
  onClearSelection: () => void;
  onBatchStatus: (status: ApiReviewProjectStatus) => void;
  onBatchDelete?: () => void;
  onRecomputeRequestStats?: (requestId: number) => void;
  recomputingRequestId?: number | null;
  isSaving: boolean;
  errorMessage?: string | null;
};

type ReviewProjectsAssignmentControls = {
  canReassignPm: boolean;
  canReassignTranslator: boolean;
  canClaimTranslator: boolean;
};

type TranslatorAssignmentAction = 'none' | 'claim' | 'reassign';

type Props = {
  status: 'loading' | 'error' | 'ready';
  errorMessage?: string;
  errorOnRetry?: () => void;
  onLoadMock?: () => void;
  projects: ReviewProjectRow[];
  requestGroups?: ReviewProjectRequestGroupRow[];
  filters: FiltersProps;
  requestFilter?: { requestId: number | null; onClear: () => void };
  canCreate?: boolean;
  adminControls?: ReviewProjectsAdminControls;
  assignmentControls?: ReviewProjectsAssignmentControls;
  displayMode?: 'list' | 'requests';
  canUseRequestMode?: boolean;
  onDisplayModeChange?: (mode: 'list' | 'requests') => void;
  expandedRequestKey?: string | null;
  onExpandedRequestKeyChange?: (key: string | null) => void;
  reviewProjectsSessionKey?: string | null;
};

type AssignmentReassignTarget =
  | {
      kind: 'pm';
      requestKey: string;
      requestName: string;
      requestId: number | null;
      projects: ReviewProjectRow[];
    }
  | {
      kind: 'translator';
      project: ReviewProjectRow;
    };

type TeamUserSummaryOption = {
  username: string;
  commonName?: string | null;
};

function getTranslatorAssignmentAction(
  project: ReviewProjectRow,
  assignmentControls?: ReviewProjectsAssignmentControls,
): TranslatorAssignmentAction {
  if (assignmentControls?.canReassignTranslator) {
    return 'reassign';
  }
  if (assignmentControls?.canClaimTranslator && project.assignedTranslatorUserId == null) {
    return 'claim';
  }
  return 'none';
}

function getErrorMessage(error: unknown, fallback: string) {
  return error instanceof Error ? error.message : fallback;
}

function buildTeamUserSummaryMap(
  ...groups: Array<Array<{ id: number; username: string; commonName?: string | null }> | undefined>
) {
  const map = new Map<number, TeamUserSummaryOption>();
  groups.forEach((users) => {
    (users ?? []).forEach((user) => {
      if (!map.has(user.id)) {
        map.set(user.id, { username: user.username, commonName: user.commonName ?? null });
      }
    });
  });
  return map;
}

function getCompactUserDisplayName(username: string | null | undefined) {
  const trimmed = username?.trim() ?? '';
  if (!trimmed) {
    return '—';
  }
  const atIndex = trimmed.indexOf('@');
  if (atIndex > 0 && atIndex === trimmed.lastIndexOf('@')) {
    return trimmed.slice(0, atIndex);
  }
  return trimmed;
}

function getUserTitle(username: string | null | undefined) {
  const trimmed = username?.trim() ?? '';
  return trimmed || undefined;
}

function buildReviewProjectDetailPath(
  projectId: number,
  reviewProjectsSessionKey?: string | null,
  options?: { requestDetails?: boolean; requestSource?: 'list' },
) {
  const params = new URLSearchParams();
  if (reviewProjectsSessionKey) {
    params.set(REVIEW_PROJECTS_SESSION_QUERY_KEY, reviewProjectsSessionKey);
  }
  if (options?.requestDetails) {
    params.set('requestDetails', '1');
  }
  if (options?.requestSource) {
    params.set('requestFrom', options.requestSource);
  }
  const query = params.toString();
  return query.length > 0
    ? `/review-projects/${projectId}?${query}`
    : `/review-projects/${projectId}`;
}

function CountsInline({ words, strings }: { words: number | null; strings: number | null }) {
  return (
    <div className="review-projects-page__count-line">
      <span className="review-projects-page__count">{formatNumber(words)}</span>
      <span className="review-projects-page__muted">&nbsp;words</span>
      <span className="review-projects-page__count-sep">&nbsp;·&nbsp;</span>
      <span className="review-projects-page__count">{formatNumber(strings)}</span>
      <span className="review-projects-page__muted">&nbsp;strings</span>
    </div>
  );
}

function formatSummaryText(resultCount: number) {
  if (resultCount === 0) {
    return 'No results';
  }
  const noun = resultCount === 1 ? 'result' : 'results';
  return `Showing ${resultCount} ${noun}`;
}

function SummaryBar({
  resultCount,
  totalWords,
  totalStrings,
  showModeToggle = false,
  displayMode = 'list',
  onDisplayModeChange,
}: {
  resultCount: number;
  totalWords: number;
  totalStrings: number;
  showModeToggle?: boolean;
  displayMode?: 'list' | 'requests';
  onDisplayModeChange?: (mode: 'list' | 'requests') => void;
}) {
  return (
    <div className="review-projects-page__summary-bar">
      <div className="review-projects-page__summary-left">{formatSummaryText(resultCount)}</div>
      <div className="review-projects-page__summary-center">
        {showModeToggle ? (
          <DisplayModeToggle mode={displayMode} onChange={(mode) => onDisplayModeChange?.(mode)} />
        ) : null}
      </div>
      <div className="review-projects-page__summary-right">
        <CountsInline words={totalWords} strings={totalStrings} />
      </div>
    </div>
  );
}

function AdminBar({
  adminControls,
  visibleCount,
}: {
  adminControls: ReviewProjectsAdminControls;
  visibleCount: number;
}) {
  const selectedCount = adminControls.selectedProjectIds.length;
  const hasSelection = selectedCount > 0;
  const disabled = adminControls.isSaving;

  return (
    <div className="review-projects-page__admin-bar" role="region" aria-label="Project actions">
      <div className="review-projects-page__admin-left">
        <span className="review-projects-page__admin-count">
          {hasSelection ? `${selectedCount} selected` : 'No selection'}
        </span>
        <button
          type="button"
          className="review-projects-page__admin-link"
          onClick={adminControls.onSelectAllVisible}
          disabled={visibleCount === 0 || disabled}
        >
          Select all visible
        </button>
        <button
          type="button"
          className="review-projects-page__admin-link"
          onClick={adminControls.onClearSelection}
          disabled={!hasSelection || disabled}
        >
          Clear
        </button>
      </div>
      <div className="review-projects-page__admin-actions">
        <button
          type="button"
          className="review-projects-page__admin-button"
          onClick={() => adminControls.onBatchStatus('CLOSED')}
          disabled={!hasSelection || disabled}
        >
          Close
        </button>
        <button
          type="button"
          className="review-projects-page__admin-button"
          onClick={() => adminControls.onBatchStatus('OPEN')}
          disabled={!hasSelection || disabled}
        >
          Reopen
        </button>
        {adminControls.onBatchDelete ? (
          <button
            type="button"
            className="review-projects-page__admin-button review-projects-page__admin-button--danger"
            onClick={adminControls.onBatchDelete}
            disabled={!hasSelection || disabled}
          >
            Delete
          </button>
        ) : null}
      </div>
      {adminControls.errorMessage ? (
        <div className="review-projects-page__admin-error">{adminControls.errorMessage}</div>
      ) : null}
    </div>
  );
}

function ContentSection({
  projects,
  rowsParentRef,
  virtualItems,
  totalSize,
  getRowRef,
  adminControls,
  assignmentControls,
  reviewProjectsSessionKey,
}: {
  projects: ReviewProjectRow[];
  rowsParentRef: React.RefObject<HTMLDivElement>;
  virtualItems: VirtualItem[];
  totalSize: number;
  getRowRef: (rowId: number) => (element: HTMLDivElement | null) => void;
  adminControls?: ReviewProjectsAdminControls;
  assignmentControls?: ReviewProjectsAssignmentControls;
  reviewProjectsSessionKey?: string | null;
}) {
  const canSelectProjects = adminControls?.enabled ?? false;
  const canReassignTranslator = assignmentControls?.canReassignTranslator ?? false;
  const canClaimTranslator = assignmentControls?.canClaimTranslator ?? false;
  const queryClient = useQueryClient();
  const selectedProjectIdSet = useMemo(
    () => new Set(adminControls?.selectedProjectIds ?? []),
    [adminControls?.selectedProjectIds],
  );
  const [reassignProject, setReassignProject] = useState<ReviewProjectRow | null>(null);
  const [reassignDraftTranslatorUserId, setReassignDraftTranslatorUserId] = useState<number | null>(
    null,
  );
  const [reassignShowAllAssignees, setReassignShowAllAssignees] = useState(false);
  const [reassignError, setReassignError] = useState<string | null>(null);

  useEffect(() => {
    if (!reassignProject) {
      return;
    }
    setReassignDraftTranslatorUserId(reassignProject.assignedTranslatorUserId ?? null);
    setReassignShowAllAssignees(false);
    setReassignError(null);
  }, [reassignProject]);

  const activeTeamId = reassignProject?.teamId ?? null;
  const isTerminologyReassignProject = isTerminologyReviewProjectType(reassignProject?.type);
  const isTranslatorClaimProject =
    reassignProject != null && !canReassignTranslator && canClaimTranslator;
  const teamTranslatorUsersQuery = useQuery({
    queryKey: ['team-users', activeTeamId, 'TRANSLATOR', 'review-projects-list-reassign'],
    queryFn: () => fetchTeamUsersByRole(activeTeamId as number, 'TRANSLATOR'),
    enabled: canReassignTranslator && reassignProject != null && activeTeamId != null,
    staleTime: 30_000,
  });
  const teamTranslatorsQuery = useQuery({
    queryKey: ['team-translators', activeTeamId, 'review-projects-list-reassign'],
    queryFn: () => fetchTeamTranslators(activeTeamId as number),
    enabled: canReassignTranslator && reassignProject != null && activeTeamId != null,
    staleTime: 30_000,
  });
  const teamLocalePoolsQuery = useQuery({
    queryKey: ['team-locale-pools', activeTeamId, 'review-projects-list-reassign'],
    queryFn: () => fetchTeamLocalePools(activeTeamId as number),
    enabled: canReassignTranslator && reassignProject != null && activeTeamId != null,
    staleTime: 30_000,
  });

  const translatorUsersById = useMemo(() => {
    const map = new Map<number, { username: string; commonName?: string | null }>();
    (teamTranslatorUsersQuery.data?.users ?? []).forEach((user) => map.set(user.id, user));
    return map;
  }, [teamTranslatorUsersQuery.data?.users]);

  const translatorOptionIds = useMemo(() => {
    if (!reassignProject || activeTeamId == null) {
      return [] as number[];
    }
    const translatorIds = (teamTranslatorsQuery.data?.userIds ?? []).filter(
      (id): id is number => id > 0,
    );
    const localeTagKey = (reassignProject.localeTag ?? '').trim().toLowerCase();
    const localePoolRow =
      teamLocalePoolsQuery.data?.entries.find(
        (entry) => entry.localeTag.trim().toLowerCase() === localeTagKey,
      ) ?? null;
    const localePoolIds =
      localePoolRow?.translatorUserIds?.filter((id): id is number => id > 0) ?? [];
    const source =
      reassignShowAllAssignees || localePoolIds.length === 0 ? translatorIds : localePoolIds;
    const ids = Array.from(new Set(source));
    if (reassignDraftTranslatorUserId != null && !ids.includes(reassignDraftTranslatorUserId)) {
      ids.unshift(reassignDraftTranslatorUserId);
    }
    return ids;
  }, [
    activeTeamId,
    reassignDraftTranslatorUserId,
    reassignProject,
    reassignShowAllAssignees,
    teamLocalePoolsQuery.data?.entries,
    teamTranslatorsQuery.data?.userIds,
  ]);

  const translatorOptions = useMemo(
    () =>
      translatorOptionIds.map((id) => {
        const user = translatorUsersById.get(id);
        const fallbackUsername =
          reassignProject?.assignedTranslatorUserId === id
            ? reassignProject.assignedTranslatorUsername
            : null;
        return {
          value: id,
          label: user?.commonName
            ? `${user.commonName} (${user.username})`
            : (user?.username ?? fallbackUsername ?? `User #${id}`),
        };
      }),
    [reassignProject, translatorOptionIds, translatorUsersById],
  );

  const reassignLoadError =
    activeTeamId == null
      ? null
      : teamTranslatorUsersQuery.error != null
        ? getErrorMessage(
            teamTranslatorUsersQuery.error,
            isTerminologyReassignProject ? 'Failed to load advisors' : 'Failed to load translators',
          )
        : teamTranslatorsQuery.error != null
          ? getErrorMessage(
              teamTranslatorsQuery.error,
              isTerminologyReassignProject
                ? 'Failed to load advisors'
                : 'Failed to load translators',
            )
          : teamLocalePoolsQuery.error != null
            ? getErrorMessage(teamLocalePoolsQuery.error, 'Failed to load locale pools')
            : null;

  const translatorReassignMutation = useMutation({
    mutationFn: async () => {
      if (!reassignProject) {
        return;
      }
      if (isTranslatorClaimProject) {
        await claimReviewProjectTranslatorAssignment(reassignProject.id);
        return;
      }
      await updateReviewProjectAssignment(reassignProject.id, {
        teamId: reassignProject.teamId,
        assignedPmUserId: reassignProject.assignedPmUserId,
        assignedTranslatorUserId: reassignDraftTranslatorUserId,
        note: null,
      });
    },
    onSuccess: async () => {
      setReassignError(null);
      setReassignProject(null);
      await queryClient.invalidateQueries({ queryKey: [REVIEW_PROJECTS_QUERY_KEY] });
      await queryClient.invalidateQueries({ queryKey: [REVIEW_PROJECT_REQUESTS_QUERY_KEY] });
    },
    onError: (error) => {
      setReassignError(error instanceof Error ? error.message : 'Failed to update assignment');
    },
  });
  const canSaveTranslatorReassign =
    reassignProject != null &&
    (canReassignTranslator ||
      (isTranslatorClaimProject && reassignProject.assignedTranslatorUserId == null)) &&
    !translatorReassignMutation.isPending &&
    reassignLoadError == null &&
    activeTeamId != null;

  if (projects.length === 0) {
    return (
      <div className="review-projects-page__rows-frame">
        <div className="review-projects-page__rows review-projects-page__rows--empty">
          <EmptyState />
        </div>
      </div>
    );
  }

  return (
    <div className="review-projects-page__rows-frame">
      <div className="review-projects-page__rows-shell">
        <VirtualList
          scrollRef={rowsParentRef}
          items={virtualItems}
          totalSize={totalSize}
          renderRow={(virtualRow: VirtualItem) => {
            const project = projects[virtualRow.index];
            if (!project) {
              return null;
            }
            return {
              key: project.id,
              props: {
                ref: getRowRef(project.id),
              },
              content: (() => {
                const translatorAssignmentAction = getTranslatorAssignmentAction(
                  project,
                  assignmentControls,
                );
                return (
                  <ReviewProjectRowView
                    project={project}
                    canSelectProjects={canSelectProjects}
                    isSelected={selectedProjectIdSet.has(project.id)}
                    onToggleSelection={adminControls?.onToggleProjectSelection}
                    translatorAssignmentAction={translatorAssignmentAction}
                    isReassignSaving={translatorReassignMutation.isPending}
                    onOpenTranslatorReassign={(nextProject) => {
                      if (translatorAssignmentAction === 'none') {
                        return;
                      }
                      setReassignProject(nextProject);
                    }}
                    reviewProjectsSessionKey={reviewProjectsSessionKey}
                  />
                );
              })(),
            };
          }}
        />
      </div>
      <Modal
        open={reassignProject != null}
        size="md"
        className="review-projects-page__reassign-dialog"
        ariaLabel={
          isTranslatorClaimProject
            ? isTerminologyReassignProject
              ? 'Claim advisor'
              : 'Claim translator'
            : isTerminologyReassignProject
              ? 'Reassign advisor'
              : 'Reassign translator'
        }
        onClose={() => {
          if (translatorReassignMutation.isPending) {
            return;
          }
          setReassignProject(null);
          setReassignError(null);
        }}
        closeOnBackdrop={!translatorReassignMutation.isPending}
      >
        {reassignProject ? (
          <>
            <div className="modal__title">
              {isTranslatorClaimProject ? 'Claim' : 'Reassign'}{' '}
              {isTerminologyReassignProject ? 'advisor' : 'translator'}
            </div>
            <div className="modal__body review-projects-page__reassign-modal">
              <div className="review-projects-page__reassign-modal-line">
                <span className="review-projects-page__reassign-modal-label">Project</span>
                <span className="review-projects-page__reassign-modal-value">
                  #{reassignProject.id}
                  {reassignProject.localeTag ? ` · ${reassignProject.localeTag}` : ''}
                </span>
              </div>
              {activeTeamId == null ? (
                <div className="review-projects-page__reassign-modal-error">
                  {isTerminologyReassignProject
                    ? 'No review team is assigned.'
                    : 'No assignment pool is available.'}
                </div>
              ) : isTranslatorClaimProject ? (
                <div className="review-projects-page__reassign-modal-help">
                  This will assign the project to you.
                </div>
              ) : reassignLoadError ? (
                <div className="review-projects-page__reassign-modal-error">
                  {reassignLoadError}
                </div>
              ) : (
                <div className="review-projects-page__reassign-modal-field">
                  <SingleSelectDropdown<number>
                    label={isTerminologyReassignProject ? 'Advisor' : 'Translator'}
                    options={translatorOptions}
                    value={reassignDraftTranslatorUserId}
                    onChange={(next) => {
                      setReassignDraftTranslatorUserId(next);
                      setReassignError(null);
                    }}
                    placeholder={
                      isTerminologyReassignProject ? 'Select advisor' : 'Select translator'
                    }
                    noneLabel={isTerminologyReassignProject ? 'No advisor' : 'No translator'}
                    buttonAriaLabel={
                      isTerminologyReassignProject ? 'Select advisor' : 'Select translator'
                    }
                    footerAction={{
                      label: isTerminologyReassignProject
                        ? reassignShowAllAssignees
                          ? 'Assigned advisors only'
                          : 'Show all advisors'
                        : reassignShowAllAssignees
                          ? 'Locale pool only'
                          : 'Show all translators',
                      onClick: () => setReassignShowAllAssignees((value) => !value),
                      disabled: translatorReassignMutation.isPending,
                    }}
                  />
                </div>
              )}
              {reassignError ? (
                <div className="review-projects-page__reassign-modal-error">{reassignError}</div>
              ) : null}
            </div>
            <div className="modal__actions">
              <button
                type="button"
                className="modal__button"
                onClick={() => {
                  if (translatorReassignMutation.isPending) {
                    return;
                  }
                  setReassignProject(null);
                  setReassignError(null);
                }}
                disabled={translatorReassignMutation.isPending}
              >
                Cancel
              </button>
              <button
                type="button"
                className="modal__button modal__button--primary"
                onClick={() => void translatorReassignMutation.mutateAsync()}
                disabled={!canSaveTranslatorReassign}
              >
                {translatorReassignMutation.isPending
                  ? 'Saving…'
                  : isTranslatorClaimProject
                    ? 'Claim'
                    : 'Save'}
              </button>
            </div>
          </>
        ) : null}
      </Modal>
    </div>
  );
}

const formatNumber = (value: number | null) => {
  if (value == null) {
    return '—';
  }
  return value.toLocaleString();
};

const buildDueDateTitle = (value: string | null, includeEarliestDueHint = false) => {
  const baseTitle = includeEarliestDueHint
    ? 'Earliest due date across projects in this request'
    : '';
  const tooltip = getLocalAndUtcDateTimeTooltip(value);
  if (!baseTitle) {
    return tooltip;
  }
  if (!tooltip) {
    return baseTitle;
  }
  return `${baseTitle}\n${tooltip}`;
};

const isPastDueDate = (value: string | null) => {
  if (!value) {
    return false;
  }
  const dueMs = Date.parse(value);
  return Number.isFinite(dueMs) && dueMs < Date.now();
};

const toFiniteNonNegative = (value: unknown) => {
  const parsed = Number(value);
  if (!Number.isFinite(parsed)) {
    return 0;
  }
  return parsed < 0 ? 0 : parsed;
};

const getAverageCount = (values: Array<number | null | undefined>) => {
  if (values.length === 0) {
    return 0;
  }
  const total = values.reduce<number>((sum, value) => sum + toFiniteNonNegative(value ?? 0), 0);
  return Math.round(total / values.length);
};

const getProgressMetrics = (decidedValue: unknown, totalValue: unknown) => {
  const decided = toFiniteNonNegative(decidedValue);
  const total = toFiniteNonNegative(totalValue);
  const rawPercent = total === 0 ? 0 : (decided / total) * 100;
  const percentValue = Math.max(0, Math.min(100, rawPercent));
  const roundedPercent = Math.floor(percentValue);
  const percentWidth =
    decided > 0 && percentValue > 0 && percentValue < 1 ? '2px' : `${percentValue}%`;
  return {
    decided,
    total,
    percentValue,
    percentWidth,
    percentLabel: `${roundedPercent}%`,
  };
};

const getProjectCompletionState = (project: ReviewProjectRow) => {
  return getCompletionState(project.decidedCount, project.textUnitCount ?? 0);
};

const getProjectProgressDoneLabel = () => 'words reviewed';

const getLanguageCompletionMetrics = (projects: ReviewProjectRow[]) => {
  const totalLanguages = projects.length;
  const completedLanguages = projects.reduce((sum, project) => {
    const { isComplete } = getProjectCompletionState(project);
    return sum + (isComplete ? 1 : 0);
  }, 0);
  const rawPercent = totalLanguages === 0 ? 0 : (completedLanguages / totalLanguages) * 100;
  const percentValue = Math.max(0, Math.min(100, rawPercent));
  const percentWidth =
    completedLanguages > 0 && percentValue > 0 && percentValue < 1 ? '2px' : `${percentValue}%`;
  return {
    completedLanguages,
    totalLanguages,
    percentWidth,
    completionLabel: `${completedLanguages}/${totalLanguages}`,
  };
};

const getTerminologyGroupProgressMetrics = (projects: ReviewProjectRow[]) => {
  const specialistProjects = projects.filter(
    (project) => project.terminologyPhase === 'SPECIALIST_INPUT',
  );
  const pmProjects = projects.filter((project) => project.terminologyPhase === 'PM_RESOLUTION');
  const completedSpecialists = specialistProjects.reduce((sum, project) => {
    const { isComplete } = getProjectCompletionState(project);
    return sum + (isComplete ? 1 : 0);
  }, 0);
  const totalSpecialists = specialistProjects.length;
  const pmDecided = pmProjects.reduce(
    (sum, project) => sum + toFiniteNonNegative(project.decidedWordCount),
    0,
  );
  const pmTotal = pmProjects.reduce(
    (sum, project) => sum + toFiniteNonNegative(project.wordCount ?? 0),
    0,
  );
  const pmProgress = getProgressMetrics(pmDecided, pmTotal);
  return {
    completedSpecialists,
    totalSpecialists,
    specialistCompletionLabel: `${completedSpecialists}/${totalSpecialists}`,
    specialistProgressTitle:
      totalSpecialists === 0
        ? 'No advisor review projects'
        : `${completedSpecialists} of ${totalSpecialists} advisor review projects complete`,
    pmPercentWidth: pmProjects.length === 0 ? '0%' : pmProgress.percentWidth,
    pmProgressLabel:
      pmProjects.length === 0 ? 'Decider none' : `Decider ${pmProgress.percentLabel}`,
    pmProgressTitle:
      pmProjects.length === 0
        ? 'No decider project'
        : `Decider reviewed: ${formatNumber(pmProgress.decided)} of ${formatNumber(pmProgress.total)} words`,
  };
};

const TOGGLE_IGNORE_SELECTOR =
  'a,button,input,select,textarea,label,[role="button"],[role="link"],[data-no-toggle="true"]';

export type ReviewProjectRequestGroupRow = {
  key: string;
  requestId: number | null;
  name: string;
  createdByUsername: string | null;
  assignedPmUsername: string | null;
  openProjectCount: number;
  closedProjectCount: number;
  localeTags: string[];
  decidedCount: number;
  decidedWordCount: number;
  textUnitCount: number;
  wordCount: number;
  dueDate: string | null;
  projects: ReviewProjectRow[];
};

function getRequestGroupTypeBadge(group: ReviewProjectRequestGroupRow): {
  label: string;
  className: string;
} {
  const uniqueTypes = Array.from(new Set(group.projects.map((project) => project.type)));
  if (uniqueTypes.length === 1) {
    const type = uniqueTypes[0];
    return {
      label: REVIEW_PROJECT_TYPE_LABELS[type] ?? REVIEW_PROJECT_TYPE_LABELS.NORMAL,
      className:
        type === 'EMERGENCY'
          ? 'review-projects-page__type-pill--emergency'
          : 'review-projects-page__type-pill--default',
    };
  }
  return {
    label: 'Mixed',
    className: 'review-projects-page__type-pill--default',
  };
}

function isTerminologyProject(project: ReviewProjectRow) {
  return isTerminologyReviewProjectType(project.type);
}

function isTerminologyRequestGroup(group: ReviewProjectRequestGroupRow) {
  return group.projects.length > 0 && group.projects.every(isTerminologyProject);
}

function getTerminologyGroupSummary(group: ReviewProjectRequestGroupRow) {
  const specialistCount = group.projects.filter(
    (project) => project.terminologyPhase === 'SPECIALIST_INPUT',
  ).length;
  const pmCount = group.projects.filter(
    (project) => project.terminologyPhase === 'PM_RESOLUTION',
  ).length;
  if (specialistCount === 0 && pmCount === 0) {
    return `${group.projects.length} terminology project${group.projects.length === 1 ? '' : 's'}`;
  }
  const specialistLabel = `${specialistCount} advisor${specialistCount === 1 ? '' : 's'}`;
  if (pmCount === 0) {
    return specialistLabel;
  }
  return `${specialistLabel} · ${pmCount} decider${pmCount === 1 ? '' : 's'}`;
}

function getTerminologyProjectPhaseLabel(project: ReviewProjectRow) {
  return project.terminologyPhase == null
    ? REVIEW_PROJECT_TYPE_LABELS[project.type]
    : REVIEW_PROJECT_TERMINOLOGY_PHASE_LABELS[project.terminologyPhase];
}

function getTerminologyProjectReviewerLabel(project: ReviewProjectRow) {
  if (project.terminologyPhase === 'PM_RESOLUTION') {
    return `Decider ${getCompactUserDisplayName(project.assignedPmUsername)}`;
  }
  return `Advisor ${getCompactUserDisplayName(project.assignedTranslatorUsername)}`;
}

function getTerminologyProjectAssigneeLabel(project: ReviewProjectRow) {
  if (project.terminologyPhase === 'PM_RESOLUTION') {
    return getCompactUserDisplayName(project.assignedPmUsername);
  }
  return getCompactUserDisplayName(project.assignedTranslatorUsername);
}

function getTerminologyProjectSortRank(project: ReviewProjectRow) {
  if (project.terminologyPhase === 'SPECIALIST_INPUT') {
    return 0;
  }
  if (project.terminologyPhase === 'PM_RESOLUTION') {
    return 1;
  }
  return 2;
}

function sortProjectsForRequestRows(projects: ReviewProjectRow[]) {
  return [...projects].sort((a, b) => {
    const aIsTerminology = isTerminologyProject(a);
    const bIsTerminology = isTerminologyProject(b);
    if (aIsTerminology !== bIsTerminology) {
      return aIsTerminology ? -1 : 1;
    }
    if (aIsTerminology && bIsTerminology) {
      const phaseDiff = getTerminologyProjectSortRank(a) - getTerminologyProjectSortRank(b);
      if (phaseDiff !== 0) {
        return phaseDiff;
      }
      const reviewerDiff = getTerminologyProjectReviewerLabel(a).localeCompare(
        getTerminologyProjectReviewerLabel(b),
      );
      if (reviewerDiff !== 0) {
        return reviewerDiff;
      }
      return a.id - b.id;
    }
    const localeDiff = (a.localeTag ?? '').localeCompare(b.localeTag ?? '');
    return localeDiff !== 0 ? localeDiff : a.id - b.id;
  });
}

function buildRequestGroups(projects: ReviewProjectRow[]): ReviewProjectRequestGroupRow[] {
  const groups = new Map<string, ReviewProjectRequestGroupRow>();
  const dueByKey = new Map<string, number | null>();
  for (const project of projects) {
    const decidedCount = toFiniteNonNegative(project.decidedCount);
    const decidedWordCount = toFiniteNonNegative(project.decidedWordCount);
    const textUnitCount = toFiniteNonNegative(project.textUnitCount ?? 0);
    const wordCount = toFiniteNonNegative(project.wordCount ?? 0);
    const key =
      project.requestId != null ? `request:${project.requestId}` : `project:${project.id}`;
    const existing = groups.get(key);
    if (!existing) {
      groups.set(key, {
        key,
        requestId: project.requestId,
        name: project.name,
        createdByUsername: project.requestCreatedByUsername ?? null,
        assignedPmUsername: project.assignedPmUsername ?? null,
        openProjectCount: project.status === 'OPEN' ? 1 : 0,
        closedProjectCount: project.status === 'CLOSED' ? 1 : 0,
        localeTags: project.localeTag ? [project.localeTag] : [],
        decidedCount,
        decidedWordCount,
        textUnitCount,
        wordCount,
        dueDate: project.dueDate ?? null,
        projects: [project],
      });
      dueByKey.set(key, project.dueDate ? Date.parse(project.dueDate) : null);
      continue;
    }

    existing.projects.push(project);
    existing.openProjectCount += project.status === 'OPEN' ? 1 : 0;
    existing.closedProjectCount += project.status === 'CLOSED' ? 1 : 0;
    existing.decidedCount += decidedCount;
    existing.decidedWordCount += decidedWordCount;
    existing.textUnitCount += textUnitCount;
    existing.wordCount += wordCount;
    if (!existing.createdByUsername && project.requestCreatedByUsername) {
      existing.createdByUsername = project.requestCreatedByUsername;
    }
    if (project.assignedPmUsername) {
      if (!existing.assignedPmUsername) {
        existing.assignedPmUsername = project.assignedPmUsername;
      } else if (
        existing.assignedPmUsername !== 'Multiple' &&
        existing.assignedPmUsername !== project.assignedPmUsername
      ) {
        existing.assignedPmUsername = 'Multiple';
      }
    }
    if (project.localeTag && !existing.localeTags.includes(project.localeTag)) {
      existing.localeTags.push(project.localeTag);
    }
    const existingDueMs = dueByKey.get(key) ?? null;
    const nextDueMs = project.dueDate ? Date.parse(project.dueDate) : null;
    if (nextDueMs != null && !Number.isNaN(nextDueMs)) {
      if (existingDueMs == null || nextDueMs < existingDueMs) {
        dueByKey.set(key, nextDueMs);
        existing.dueDate = project.dueDate;
      }
    }
  }

  return Array.from(groups.values())
    .map((group) => ({
      ...group,
      localeTags: [...group.localeTags].sort((a, b) => a.localeCompare(b)),
      projects: sortProjectsForRequestRows(group.projects),
    }))
    .sort((a, b) => {
      if (a.requestId != null && b.requestId != null) {
        return b.requestId - a.requestId;
      }
      const aId = a.projects[0]?.id ?? 0;
      const bId = b.projects[0]?.id ?? 0;
      return bId - aId;
    });
}

function DisplayModeToggle({
  mode,
  onChange,
}: {
  mode: 'list' | 'requests';
  onChange: (mode: 'list' | 'requests') => void;
}) {
  return (
    <div className="review-projects-page__mode-toggle" role="group" aria-label="Display mode">
      <button
        type="button"
        className={`review-projects-page__mode-button${mode === 'requests' ? ' is-active' : ''}`}
        onClick={() => onChange('requests')}
        aria-pressed={mode === 'requests'}
      >
        By request
      </button>
      <button
        type="button"
        className={`review-projects-page__mode-button${mode === 'list' ? ' is-active' : ''}`}
        onClick={() => onChange('list')}
        aria-pressed={mode === 'list'}
      >
        List
      </button>
    </div>
  );
}

function FilterControls({
  filters,
  canCreate,
  displayMode,
}: {
  filters: FiltersProps;
  canCreate: boolean;
  displayMode: 'list' | 'requests';
}) {
  const dateQuickRanges = getStandardDateQuickRanges();
  const assignedOptions = [
    { value: 'TO_ME', label: 'To me' },
    { value: 'TO_TEAM', label: 'To team' },
  ];
  const selectedTeamLabels = filters.teamOptions
    .filter((option) => filters.teamValues.includes(option.value))
    .map((option) => option.label);
  const allTeamValues = filters.teamOptions.map((option) => option.value);
  const availableTeamValueSet = new Set(allTeamValues);
  const myTeamValues =
    filters.myTeamIds?.filter((teamId) => availableTeamValueSet.has(teamId)) ?? [];
  const isMyTeamSelectionActive =
    myTeamValues.length > 0 && hasSameSet(filters.teamValues, myTeamValues);
  const isAllTeamSelectionActive =
    !isMyTeamSelectionActive &&
    allTeamValues.length > 0 &&
    hasSameSet(filters.teamValues, allTeamValues);
  const teamSummary =
    filters.teamValues.length === 0
      ? undefined
      : isMyTeamSelectionActive
        ? 'My teams'
        : selectedTeamLabels.length === 1
          ? selectedTeamLabels[0]
          : `${filters.teamValues.length} teams`;
  const teamSection = filters.showTeamFilter
    ? [
        {
          kind: 'searchable-multi' as const,
          label: 'Team',
          options: filters.teamOptions.map((option) => ({
            value: option.value,
            label: option.label,
          })),
          values: filters.teamValues,
          onChange: (values: Array<string | number>) =>
            filters.onTeamChange(values.map((value) => Number(value))),
          quickActions: [
            {
              label: 'All',
              onClick: () => filters.onTeamChange(allTeamValues),
              disabled: allTeamValues.length === 0,
              active: isAllTeamSelectionActive,
              ariaLabel: 'Select all teams',
            },
            ...(myTeamValues.length > 0
              ? [
                  {
                    label: 'My teams',
                    onClick: () => filters.onTeamChange(myTeamValues),
                    active: isMyTeamSelectionActive,
                    ariaLabel: 'Select my teams',
                  },
                ]
              : []),
            {
              label: 'None',
              onClick: () => filters.onTeamChange([]),
              active: filters.teamValues.length === 0,
              ariaLabel: 'Clear team selection',
            },
          ],
          summary: teamSummary,
          searchPlaceholder: 'Search teams',
          noResultsLabel: 'No teams',
          selectionHint:
            filters.teamValues.length === 0 ? 'All teams' : `${filters.teamValues.length} selected`,
          indented: true,
        },
      ]
    : [];
  const modeSpecificSections =
    displayMode === 'requests'
      ? [
          {
            kind: 'radio' as const,
            label: 'Request status',
            options: filters.requestStatusOptions as Array<FilterOption<string | number>>,
            value: filters.requestStatusValue,
            onChange: (value: string | number) =>
              filters.onRequestStatusChange(value as RequestStatusFilter),
          },
          {
            kind: 'radio' as const,
            label: 'Project status',
            options: filters.projectStatusOptions as Array<FilterOption<string | number>>,
            value: filters.projectStatusValue as string,
            onChange: (value: string | number) =>
              filters.onProjectStatusChange(value as ApiReviewProjectStatus | 'all'),
          },
          {
            kind: 'radio' as const,
            label: 'Project completion',
            options: filters.projectCompletionOptions as Array<FilterOption<string | number>>,
            value: filters.projectCompletionValue,
            onChange: (value: string | number) =>
              filters.onProjectCompletionChange(value as CompletionFilter),
          },
        ]
      : [
          {
            kind: 'radio' as const,
            label: 'Project status',
            options: filters.projectStatusOptions as Array<FilterOption<string | number>>,
            value: filters.projectStatusValue as string,
            onChange: (value: string | number) =>
              filters.onProjectStatusChange(value as ApiReviewProjectStatus | 'all'),
          },
          {
            kind: 'radio' as const,
            label: 'Project completion',
            options: filters.projectCompletionOptions as Array<FilterOption<string | number>>,
            value: filters.projectCompletionValue,
            onChange: (value: string | number) =>
              filters.onProjectCompletionChange(value as CompletionFilter),
          },
        ];

  return (
    <div className="review-projects-page__bar">
      <LocaleMultiSelect
        options={filters.localeOptions}
        selectedTags={filters.selectedLocaleTags}
        onChange={filters.onLocaleChange}
        buttonAriaLabel="Filter by locale"
        myLocaleTags={filters.myLocaleTags}
        showSelectionPresets
      />
      <SearchControl
        value={filters.searchQuery}
        onChange={filters.onSearchChange}
        placeholder={
          filters.searchField === 'id'
            ? 'Search by project #id'
            : filters.searchField === 'requestId'
              ? 'Search by request #id'
              : filters.searchField === 'createdBy'
                ? 'Search by creator username'
                : 'Search by project name'
        }
        inputAriaLabel="Search projects"
        className="review-projects-page__searchcontrol"
        trailing={
          filters.searchField === 'createdBy' && filters.creatorFilter !== 'mine' ? (
            <button
              type="button"
              className="review-projects-page__search-mine"
              onClick={() => filters.onCreatorFilterChange('mine')}
              aria-label="Use my username"
              title="Use my username"
            >
              mine
            </button>
          ) : null
        }
        leading={
          <MultiSectionFilterChip
            ariaLabel="Search options"
            closeOnSelection
            align="left"
            className="review-projects-page__searchmode"
            classNames={{
              button: 'filter-chip__button',
              panel: 'filter-chip__panel',
              section: 'filter-chip__section',
              label: 'filter-chip__label',
              list: 'filter-chip__list',
              option: 'filter-chip__option',
            }}
            summary={`${
              filters.searchField === 'id'
                ? 'ID'
                : filters.searchField === 'requestId'
                  ? 'Request'
                  : filters.searchField === 'createdBy'
                    ? 'Creator'
                    : 'Name'
            } · ${
              filters.searchType === 'contains'
                ? 'Contains'
                : filters.searchType === 'exact'
                  ? 'Exact'
                  : 'iLike'
            }`}
            sections={[
              {
                kind: 'radio',
                label: 'Field',
                options: [
                  { value: 'name', label: 'Name' },
                  { value: 'id', label: 'ID' },
                  { value: 'requestId', label: 'Request ID' },
                  { value: 'createdBy', label: 'Creator' },
                ],
                value: filters.searchField,
                onChange: (value) =>
                  filters.onSearchFieldChange(value as 'name' | 'id' | 'requestId' | 'createdBy'),
              },
              {
                kind: 'radio',
                label: 'Match',
                options: [
                  {
                    value: 'contains',
                    label: 'Contains',
                    helper: CONTAINS_SEARCH_HELPER,
                  },
                  { value: 'exact', label: 'Exact' },
                  {
                    value: 'ilike',
                    label: 'iLike',
                    helper: ILIKE_SEARCH_HELPER,
                  },
                ],
                value: filters.searchType,
                onChange: (value) =>
                  filters.onSearchTypeChange(value as 'contains' | 'exact' | 'ilike'),
              },
            ]}
          />
        }
      />
      <MultiSectionFilterChip
        ariaLabel="Filter by assigned scope, team, type, request status, project status, project completion, size, and date"
        align="right"
        className="review-projects-page__filter-chip"
        sections={[
          {
            kind: 'radio',
            label: 'Assigned',
            options: assignedOptions,
            value: filters.assignedScope,
            onChange: (value) =>
              filters.onAssignedScopeChange(value as ApiReviewProjectAssignedScope),
          },
          ...teamSection,
          {
            kind: 'radio',
            label: 'Type',
            options: filters.typeOptions,
            value: filters.typeValue as string,
            onChange: (value) => filters.onTypeChange(value as ApiReviewProjectType | 'all'),
          },
          ...modeSpecificSections,
          {
            kind: 'size',
            label: 'Result size limit',
            options: filters.limitOptions,
            value: filters.limitValue,
            onChange: filters.onLimitChange,
          },
          {
            kind: 'date',
            label: 'Due date',
            after: filters.dueAfter,
            before: filters.dueBefore,
            onChangeAfter: filters.onChangeDueAfter,
            onChangeBefore: filters.onChangeDueBefore,
            quickRanges: dateQuickRanges,
            onClear: () => {
              filters.onChangeDueAfter(null);
              filters.onChangeDueBefore(null);
            },
          },
          {
            kind: 'date',
            label: 'Created date',
            after: filters.createdAfter,
            before: filters.createdBefore,
            onChangeAfter: filters.onChangeCreatedAfter,
            onChangeBefore: filters.onChangeCreatedBefore,
            quickRanges: dateQuickRanges,
            onClear: () => {
              filters.onChangeCreatedAfter(null);
              filters.onChangeCreatedBefore(null);
            },
          },
        ]}
      />
      {canCreate ? (
        <Link to="/review-projects/new" className="review-projects-page__create-button">
          New Project
        </Link>
      ) : null}
    </div>
  );
}

function LoadingState() {
  return (
    <div className="review-projects-page__state review-projects-page__state--loading" role="status">
      <div className="spinner spinner--md" aria-hidden />
      <div>Loading review projects…</div>
    </div>
  );
}

function ErrorState({ message, onRetry }: { message?: string; onRetry?: () => void }) {
  return (
    <div className="review-projects-page__state review-projects-page__state--error">
      <div>{message || 'Something went wrong while loading review projects.'}</div>
      {onRetry ? (
        <button type="button" className="review-projects-page__state-action" onClick={onRetry}>
          Try again
        </button>
      ) : null}
    </div>
  );
}

function EmptyState() {
  return (
    <div className="review-projects-page__empty">
      <div className="review-projects-page__empty-copy hint">
        No review projects match these filters. Adjust locale, type, status, completion, date, or
        search.
      </div>
    </div>
  );
}

function ReviewProjectRowView({
  project,
  canSelectProjects,
  isSelected,
  onToggleSelection,
  translatorAssignmentAction,
  isReassignSaving,
  onOpenTranslatorReassign,
  reviewProjectsSessionKey,
}: {
  project: ReviewProjectRow;
  canSelectProjects: boolean;
  isSelected: boolean;
  onToggleSelection?: (projectId: number) => void;
  translatorAssignmentAction?: TranslatorAssignmentAction;
  isReassignSaving?: boolean;
  onOpenTranslatorReassign?: (project: ReviewProjectRow) => void;
  reviewProjectsSessionKey?: string | null;
}) {
  const { decided, total, percentWidth, percentLabel } = getProgressMetrics(
    project.decidedWordCount,
    project.wordCount ?? 0,
  );
  const progressDoneLabel = getProjectProgressDoneLabel();
  const localeTag = project.localeTag;
  const typeClass =
    project.type === 'EMERGENCY'
      ? 'review-projects-page__type-pill--emergency'
      : 'review-projects-page__type-pill--default';
  const isTerminology = isTerminologyProject(project);
  const pmRoleLabel = isTerminology ? 'Decider' : 'PM';
  const translatorRoleLabel = isTerminology ? 'Advisor' : 'Translator';
  const effectiveTranslatorAssignmentAction = translatorAssignmentAction ?? 'none';
  const canUpdateTranslatorAssignment = effectiveTranslatorAssignmentAction !== 'none';
  const isTranslatorClaimAction = effectiveTranslatorAssignmentAction === 'claim';
  const isPastDue = project.status !== 'CLOSED' && isPastDueDate(project.dueDate);

  return (
    <div className="review-projects-page__row-card">
      <div className="review-projects-page__row-grid">
        <div className="review-projects-page__project">
          <div className="review-projects-page__id-row">
            {canSelectProjects ? (
              <label className="review-projects-page__select">
                <input
                  type="checkbox"
                  className="review-projects-page__select-input"
                  checked={isSelected}
                  onChange={() => onToggleSelection?.(project.id)}
                  aria-label={`Select review project ${project.id}`}
                />
              </label>
            ) : null}
            <Link
              to={buildReviewProjectDetailPath(project.id, reviewProjectsSessionKey)}
              className="review-projects-page__link"
            >
              <span className="review-projects-page__project-name">{project.name}</span>
            </Link>
            <span className="review-projects-page__project-info-id">Project #{project.id}</span>
            {project.requestId != null && (
              <span className="review-projects-page__project-info-id">
                Request #{project.requestId}
              </span>
            )}
          </div>
        </div>
        <div className="review-projects-page__counts">
          <CountsInline words={project.wordCount ?? null} strings={project.textUnitCount ?? null} />
        </div>
        <div className="review-projects-page__type">
          <Pill className={`review-projects-page__type-pill ${typeClass}`}>
            {REVIEW_PROJECT_TYPE_LABELS[project.type] ?? REVIEW_PROJECT_TYPE_LABELS.NORMAL}
          </Pill>
          {isTerminology && project.terminologyPhase != null ? (
            <Pill className="review-projects-page__type-pill">
              {REVIEW_PROJECT_TERMINOLOGY_PHASE_LABELS[project.terminologyPhase]}
            </Pill>
          ) : null}
        </div>
        <div className="review-projects-page__meta">
          {project.status === 'CLOSED' ? (
            <Pill className="review-projects-page__status-pill status-closed">
              {REVIEW_PROJECT_STATUS_LABELS[project.status]}
            </Pill>
          ) : project.dueDate ? (
            <span
              className={isPastDue ? 'review-projects-page__due-date--overdue' : undefined}
              title={buildDueDateTitle(project.dueDate)}
            >
              Due {formatDateTime(project.dueDate)}
            </span>
          ) : null}
          <span className="review-projects-page__request-meta-inline review-projects-page__list-assignment-inline">
            <span
              className="review-projects-page__request-created-by"
              title={getUserTitle(project.requestCreatedByUsername)}
            >
              by {getCompactUserDisplayName(project.requestCreatedByUsername)}
            </span>
            <span className="review-projects-page__request-dot" aria-hidden="true">
              ·
            </span>
            <span
              className="review-projects-page__request-assignee"
              title={getUserTitle(project.assignedPmUsername)}
            >
              {pmRoleLabel} {getCompactUserDisplayName(project.assignedPmUsername)}
            </span>
            <span className="review-projects-page__request-dot" aria-hidden="true">
              ·
            </span>
            {canUpdateTranslatorAssignment ? (
              <button
                type="button"
                className="review-projects-page__inline-action review-projects-page__request-assignee"
                onClick={() => {
                  if (!isReassignSaving) {
                    onOpenTranslatorReassign?.(project);
                  }
                }}
                disabled={isReassignSaving}
                aria-label={
                  isTranslatorClaimAction
                    ? isTerminology
                      ? 'Claim advisor'
                      : 'Claim translator'
                    : isTerminology
                      ? 'Reassign advisor'
                      : 'Reassign translator'
                }
                title={
                  isTranslatorClaimAction
                    ? `Claim ${translatorRoleLabel.toLowerCase()} assignment`
                    : (getUserTitle(project.assignedTranslatorUsername) ?? 'Unassigned')
                }
              >
                {!isTranslatorClaimAction && isTerminology ? `${translatorRoleLabel} ` : ''}
                {isTranslatorClaimAction
                  ? 'Claim'
                  : getCompactUserDisplayName(project.assignedTranslatorUsername)}
              </button>
            ) : (
              <span
                className="review-projects-page__request-assignee"
                title={getUserTitle(project.assignedTranslatorUsername)}
              >
                {isTerminology ? `${translatorRoleLabel} ` : ''}
                {getCompactUserDisplayName(project.assignedTranslatorUsername)}
              </span>
            )}
          </span>
        </div>
        <div className="review-projects-page__locales">
          {isTerminology ? (
            <div className="review-projects-page__pill-list">
              <Pill className="review-projects-page__type-pill">
                {getTerminologyProjectPhaseLabel(project)}
              </Pill>
            </div>
          ) : localeTag ? (
            <div className="review-projects-page__pill-list">
              <LocalePill
                className="review-projects-page__pill review-projects-page__pill--locale"
                bcp47Tag={localeTag}
                labelMode="tag"
              />
            </div>
          ) : (
            <span className="review-projects-page__muted">No locale</span>
          )}
        </div>
        <div
          className="review-projects-page__progress review-projects-page__progress-tooltip"
          data-tooltip={`${formatNumber(decided)} of ${formatNumber(total)} ${progressDoneLabel}`}
          aria-label={`${formatNumber(decided)} of ${formatNumber(total)} ${progressDoneLabel}`}
        >
          <div className="review-projects-page__progress-bar">
            <div
              className="review-projects-page__progress-fill"
              style={{ width: percentWidth }}
              aria-hidden
            />
          </div>
          <div className="review-projects-page__progress-meta">
            <div className="review-projects-page__progress-percent">
              {percentLabel} {progressDoneLabel}
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}

function SelectionCheckbox({
  checked,
  indeterminate = false,
  disabled = false,
  ariaLabel,
  onChange,
  className,
}: {
  checked: boolean;
  indeterminate?: boolean;
  disabled?: boolean;
  ariaLabel: string;
  onChange: () => void;
  className?: string;
}) {
  return (
    <label
      className={`review-projects-page__select${className ? ` ${className}` : ''}`}
      data-no-toggle="true"
    >
      <input
        ref={(element) => {
          if (element) {
            element.indeterminate = indeterminate && !checked;
          }
        }}
        type="checkbox"
        className="review-projects-page__select-input"
        checked={checked}
        disabled={disabled}
        onChange={onChange}
        aria-label={ariaLabel}
      />
    </label>
  );
}

function RequestGroupsSection({
  groups,
  expandedKey,
  onToggleExpanded,
  onFilterByRequest,
  adminControls,
  assignmentControls,
  projectStatusFilter = 'all',
  projectCompletionFilter = 'all',
  reviewProjectsSessionKey,
}: {
  groups: ReviewProjectRequestGroupRow[];
  expandedKey: string | null;
  onToggleExpanded: (key: string) => void;
  onFilterByRequest: (requestId: number) => void;
  adminControls?: ReviewProjectsAdminControls;
  assignmentControls?: ReviewProjectsAssignmentControls;
  projectStatusFilter?: ApiReviewProjectStatus | 'all';
  projectCompletionFilter?: CompletionFilter;
  reviewProjectsSessionKey?: string | null;
}) {
  const resolveLocaleDisplayName = useLocaleDisplayNameResolver();
  const canSelectProjects = adminControls?.enabled ?? false;
  const canReassignPm = assignmentControls?.canReassignPm ?? false;
  const canReassignTranslator = assignmentControls?.canReassignTranslator ?? false;
  const canClaimTranslator = assignmentControls?.canClaimTranslator ?? false;
  const queryClient = useQueryClient();
  const selectedProjectIdSet = useMemo(
    () => new Set(adminControls?.selectedProjectIds ?? []),
    [adminControls?.selectedProjectIds],
  );
  const visibleGroupRows = useMemo(
    () =>
      groups
        .map((group) => ({
          group,
          visibleProjects: sortProjectsForRequestRows(
            getVisibleProjectsForRequest(
              group.projects,
              projectStatusFilter,
              projectCompletionFilter,
            ),
          ),
        }))
        .filter(({ visibleProjects }) => visibleProjects.length > 0),
    [groups, projectCompletionFilter, projectStatusFilter],
  );
  const [reassignTarget, setReassignTarget] = useState<AssignmentReassignTarget | null>(null);
  const [reassignDraftUserId, setReassignDraftUserId] = useState<number | null>(null);
  const [reassignShowAllAssignees, setReassignShowAllAssignees] = useState(false);
  const [reassignError, setReassignError] = useState<string | null>(null);

  const activeTeamId = useMemo(() => {
    if (!reassignTarget) {
      return null;
    }
    if (reassignTarget.kind === 'translator') {
      return reassignTarget.project.teamId ?? null;
    }
    const uniqueTeamIds = Array.from(
      new Set(reassignTarget.projects.map((project) => project.teamId).filter((id) => id != null)),
    );
    return uniqueTeamIds.length === 1 ? (uniqueTeamIds[0] ?? null) : null;
  }, [reassignTarget]);

  const hasMixedTeamsForPmTarget =
    reassignTarget?.kind === 'pm'
      ? Array.from(
          new Set(
            reassignTarget.projects.map((project) => project.teamId).filter((id) => id != null),
          ),
        ).length > 1
      : false;
  const isTerminologyPmReassignTarget =
    reassignTarget?.kind === 'pm' && reassignTarget.projects.every(isTerminologyProject);

  useEffect(() => {
    if (!reassignTarget) {
      return;
    }
    if (reassignTarget.kind === 'translator') {
      setReassignDraftUserId(reassignTarget.project.assignedTranslatorUserId ?? null);
    } else {
      const uniquePmIds = Array.from(
        new Set(
          reassignTarget.projects
            .map((project) => project.assignedPmUserId)
            .filter((id) => id != null),
        ),
      );
      setReassignDraftUserId(uniquePmIds.length === 1 ? (uniquePmIds[0] ?? null) : null);
    }
    setReassignShowAllAssignees(false);
    setReassignError(null);
  }, [reassignTarget]);

  const reassignPmUsersQuery = useQuery({
    queryKey: ['team-users', activeTeamId, 'PM', 'review-projects-reassign'],
    queryFn: () => fetchTeamUsersByRole(activeTeamId as number, 'PM'),
    enabled:
      canReassignPm &&
      reassignTarget != null &&
      activeTeamId != null &&
      (reassignTarget.kind === 'pm' || reassignShowAllAssignees),
    staleTime: 30_000,
  });
  const reassignTranslatorUsersQuery = useQuery({
    queryKey: ['team-users', activeTeamId, 'TRANSLATOR', 'review-projects-reassign'],
    queryFn: () => fetchTeamUsersByRole(activeTeamId as number, 'TRANSLATOR'),
    enabled:
      reassignTarget != null &&
      activeTeamId != null &&
      ((canReassignTranslator && reassignTarget.kind === 'translator') ||
        (canReassignPm && isTerminologyPmReassignTarget)),
    staleTime: 30_000,
  });
  const reassignPmPoolQuery = useQuery({
    queryKey: ['team-pm-pool', activeTeamId, 'review-projects-reassign'],
    queryFn: () => fetchTeamPmPool(activeTeamId as number),
    enabled:
      canReassignPm &&
      reassignTarget != null &&
      reassignTarget.kind === 'pm' &&
      activeTeamId != null &&
      !isTerminologyPmReassignTarget,
    staleTime: 30_000,
  });
  const reassignTranslatorsQuery = useQuery({
    queryKey: ['team-translators', activeTeamId, 'review-projects-reassign'],
    queryFn: () => fetchTeamTranslators(activeTeamId as number),
    enabled:
      canReassignTranslator &&
      reassignTarget != null &&
      reassignTarget.kind === 'translator' &&
      activeTeamId != null,
    staleTime: 30_000,
  });
  const reassignLocalePoolsQuery = useQuery({
    queryKey: ['team-locale-pools', activeTeamId, 'review-projects-reassign'],
    queryFn: () => fetchTeamLocalePools(activeTeamId as number),
    enabled:
      canReassignTranslator &&
      reassignTarget != null &&
      reassignTarget.kind === 'translator' &&
      activeTeamId != null,
    staleTime: 30_000,
  });

  const reassignPmUsersById = useMemo(() => {
    return buildTeamUserSummaryMap(
      reassignPmUsersQuery.data?.users,
      isTerminologyPmReassignTarget ? reassignTranslatorUsersQuery.data?.users : undefined,
    );
  }, [
    isTerminologyPmReassignTarget,
    reassignPmUsersQuery.data?.users,
    reassignTranslatorUsersQuery.data?.users,
  ]);

  const reassignTranslatorUsersById = useMemo(() => {
    return buildTeamUserSummaryMap(reassignTranslatorUsersQuery.data?.users);
  }, [reassignTranslatorUsersQuery.data?.users]);

  const reassignPmUserIdSet = useMemo(
    () => new Set((reassignPmUsersQuery.data?.users ?? []).map((user) => user.id)),
    [reassignPmUsersQuery.data?.users],
  );

  const reassignTranslatorUserIdSet = useMemo(
    () => new Set((reassignTranslatorUsersQuery.data?.users ?? []).map((user) => user.id)),
    [reassignTranslatorUsersQuery.data?.users],
  );

  const reassignOptionIds = useMemo(() => {
    if (!reassignTarget || activeTeamId == null) {
      return [] as number[];
    }
    const pmPoolIds = (reassignPmPoolQuery.data?.userIds ?? []).filter(
      (id): id is number => id > 0,
    );
    const translatorIds = (reassignTranslatorsQuery.data?.userIds ?? []).filter(
      (id): id is number => id > 0,
    );
    let baseIds: number[] = [];
    let allRoleIds: number[] = [];
    if (reassignTarget.kind === 'pm') {
      if (isTerminologyPmReassignTarget) {
        allRoleIds = [
          ...(reassignPmUsersQuery.data?.users ?? []).map((user) => user.id),
          ...(reassignTranslatorUsersQuery.data?.users ?? []).map((user) => user.id),
        ].filter((id): id is number => id > 0);
        baseIds = (reassignTranslatorUsersQuery.data?.users ?? [])
          .map((user) => user.id)
          .filter((id): id is number => id > 0);
      } else {
        baseIds = pmPoolIds;
        allRoleIds = (reassignPmUsersQuery.data?.users ?? [])
          .map((user) => user.id)
          .filter((id): id is number => id > 0);
      }
    } else {
      const localeTagKey = (reassignTarget.project.localeTag ?? '').trim().toLowerCase();
      const localePoolRow =
        reassignLocalePoolsQuery.data?.entries.find(
          (entry) => entry.localeTag.trim().toLowerCase() === localeTagKey,
        ) ?? null;
      baseIds =
        (localePoolRow?.translatorUserIds?.filter((id): id is number => id > 0) ?? []).length > 0
          ? (localePoolRow?.translatorUserIds?.filter((id): id is number => id > 0) ?? [])
          : translatorIds;
      allRoleIds = translatorIds;
    }

    const source = reassignShowAllAssignees ? allRoleIds : baseIds;
    const ids = Array.from(new Set(source));
    if (reassignDraftUserId != null && !ids.includes(reassignDraftUserId)) {
      ids.unshift(reassignDraftUserId);
    }
    return ids;
  }, [
    activeTeamId,
    reassignDraftUserId,
    reassignLocalePoolsQuery.data?.entries,
    reassignPmUsersQuery.data?.users,
    reassignPmPoolQuery.data?.userIds,
    reassignShowAllAssignees,
    reassignTarget,
    reassignTranslatorUsersQuery.data?.users,
    reassignTranslatorsQuery.data?.userIds,
    isTerminologyPmReassignTarget,
  ]);

  const reassignOptions = useMemo(
    () =>
      reassignOptionIds.map((id) => {
        const user =
          reassignTarget?.kind === 'pm'
            ? reassignPmUsersById.get(id)
            : reassignTranslatorUsersById.get(id);
        const fallbackUsername =
          reassignTarget?.kind === 'pm'
            ? reassignTarget.projects
                .map((project) =>
                  project.assignedPmUserId === id ? project.assignedPmUsername : null,
                )
                .find((value): value is string => Boolean(value && value.trim()))
            : reassignTarget?.project.assignedTranslatorUserId === id
              ? reassignTarget.project.assignedTranslatorUsername
              : null;
        const roleHelperParts =
          reassignTarget?.kind === 'pm' && isTerminologyPmReassignTarget
            ? [
                reassignPmUserIdSet.has(id) ? 'PM' : null,
                reassignTranslatorUserIdSet.has(id) ? 'Linguist' : null,
              ].filter((role): role is string => role != null)
            : [];
        const roleHelper = roleHelperParts.length > 0 ? roleHelperParts.join(' + ') : undefined;
        return {
          value: id,
          label: user?.commonName
            ? `${user.commonName} (${user.username})`
            : (user?.username ?? fallbackUsername ?? `User #${id}`),
          helper: roleHelper,
        };
      }),
    [
      isTerminologyPmReassignTarget,
      reassignOptionIds,
      reassignPmUserIdSet,
      reassignPmUsersById,
      reassignTarget,
      reassignTranslatorUserIdSet,
      reassignTranslatorUsersById,
    ],
  );

  const isTranslatorClaimTarget =
    reassignTarget?.kind === 'translator' && !canReassignTranslator && canClaimTranslator;

  const reassignLoadError =
    activeTeamId == null || reassignTarget == null
      ? null
      : reassignTarget.kind === 'pm'
        ? reassignPmUsersQuery.error != null
          ? getErrorMessage(reassignPmUsersQuery.error, 'Failed to load project managers')
          : isTerminologyPmReassignTarget && reassignTranslatorUsersQuery.error != null
            ? getErrorMessage(reassignTranslatorUsersQuery.error, 'Failed to load linguists')
            : reassignPmPoolQuery.error != null
              ? getErrorMessage(reassignPmPoolQuery.error, 'Failed to load PM pool')
              : null
        : reassignTranslatorUsersQuery.error != null
          ? getErrorMessage(reassignTranslatorUsersQuery.error, 'Failed to load translators')
          : reassignTranslatorsQuery.error != null
            ? getErrorMessage(reassignTranslatorsQuery.error, 'Failed to load translators')
            : reassignLocalePoolsQuery.error != null
              ? getErrorMessage(reassignLocalePoolsQuery.error, 'Failed to load locale pools')
              : null;

  const reassignMutation = useMutation({
    mutationFn: async () => {
      if (!reassignTarget) {
        return;
      }
      if (reassignTarget.kind === 'translator') {
        const project = reassignTarget.project;
        if (isTranslatorClaimTarget) {
          await claimReviewProjectTranslatorAssignment(project.id);
          return;
        }
        await updateReviewProjectAssignment(project.id, {
          teamId: project.teamId,
          assignedPmUserId: project.assignedPmUserId,
          assignedTranslatorUserId: reassignDraftUserId,
          note: null,
        });
        return;
      }

      if (reassignTarget.requestId == null) {
        throw new Error(
          isTerminologyPmReassignTarget
            ? 'Request ID is required for decider reassignment'
            : 'Request ID is required for PM reassignment',
        );
      }
      await updateReviewProjectRequestPmAssignment(reassignTarget.requestId, {
        assignedPmUserId: reassignDraftUserId,
        note: null,
      });
    },
    onSuccess: async () => {
      setReassignError(null);
      setReassignTarget(null);
      await queryClient.invalidateQueries({ queryKey: [REVIEW_PROJECTS_QUERY_KEY] });
      await queryClient.invalidateQueries({ queryKey: [REVIEW_PROJECT_REQUESTS_QUERY_KEY] });
    },
    onError: (error) => {
      setReassignError(error instanceof Error ? error.message : 'Failed to update assignment');
    },
  });

  const openPmReassign = useCallback((group: ReviewProjectRequestGroupRow) => {
    setReassignTarget({
      kind: 'pm',
      requestKey: group.key,
      requestName: group.name,
      requestId: group.requestId,
      projects: group.projects,
    });
  }, []);

  const openTranslatorReassign = useCallback((project: ReviewProjectRow) => {
    setReassignTarget({ kind: 'translator', project });
  }, []);

  const closeReassignModal = useCallback(() => {
    if (reassignMutation.isPending) {
      return;
    }
    setReassignTarget(null);
    setReassignError(null);
  }, [reassignMutation.isPending]);

  const isSpecialistReassignTarget =
    reassignTarget?.kind === 'translator' &&
    isTerminologyReviewProjectType(reassignTarget.project.type);
  const isTerminologyReassignTarget =
    reassignTarget?.kind === 'translator'
      ? isTerminologyReviewProjectType(reassignTarget.project.type)
      : (reassignTarget?.projects.length ?? 0) > 0 &&
        reassignTarget?.projects.every(isTerminologyProject);
  const translatorRoleLabel = isSpecialistReassignTarget ? 'Advisor' : 'Translator';
  const defaultScopeLabel = isTerminologyPmReassignTarget
    ? 'Linguists only'
    : isTerminologyReassignTarget && reassignTarget?.kind === 'translator'
      ? 'Assigned advisors only'
      : reassignTarget?.kind === 'translator'
        ? 'Locale pool only'
        : 'PM pool only';
  const showAllAssigneesLabel = isTerminologyPmReassignTarget
    ? 'All team users'
    : reassignTarget?.kind === 'pm'
      ? 'Show all PMs'
      : isTerminologyReassignTarget
        ? 'Show all advisors'
        : 'Show all translators';
  const canSaveReassign =
    reassignTarget != null &&
    (reassignTarget.kind === 'pm'
      ? canReassignPm
      : canReassignTranslator ||
        (isTranslatorClaimTarget && reassignTarget.project.assignedTranslatorUserId == null)) &&
    !reassignMutation.isPending &&
    !hasMixedTeamsForPmTarget &&
    activeTeamId != null;

  if (visibleGroupRows.length === 0) {
    return (
      <div className="review-projects-page__rows-frame">
        <div className="review-projects-page__rows review-projects-page__rows--empty">
          <EmptyState />
        </div>
      </div>
    );
  }

  return (
    <div className="review-projects-page__rows-frame">
      <div className="review-projects-page__rows-shell">
        <div className="review-projects-page__rows">
          {visibleGroupRows.map(({ group, visibleProjects }) => {
            const isExpanded = expandedKey === group.key;
            const isTerminologyGroup = isTerminologyRequestGroup(group);
            const visibleGroupProjectIds = visibleProjects.map((project) => project.id);
            const requestEditProjectId = group.projects[0]?.id ?? null;
            const selectedInGroup = visibleGroupProjectIds.filter((projectId) =>
              selectedProjectIdSet.has(projectId),
            ).length;
            const allSelectedInGroup =
              visibleGroupProjectIds.length > 0 &&
              selectedInGroup === visibleGroupProjectIds.length;
            const partiallySelectedInGroup = selectedInGroup > 0 && !allSelectedInGroup;
            const { completedLanguages, totalLanguages, percentWidth, completionLabel } =
              getLanguageCompletionMetrics(group.projects);
            const terminologyProgress = isTerminologyGroup
              ? getTerminologyGroupProgressMetrics(group.projects)
              : null;
            const isGroupPastDue =
              visibleProjects.some((project) => project.status !== 'CLOSED') &&
              isPastDueDate(group.dueDate);
            const averageWordCount = getAverageCount(
              group.projects.map((project) => project.wordCount),
            );
            const averageStringCount = getAverageCount(
              group.projects.map((project) => project.textUnitCount),
            );
            const typeBadge = getRequestGroupTypeBadge(group);
            const onCardToggleClick = (event: MouseEvent<HTMLElement>) => {
              const target = event.target as HTMLElement | null;
              if (target && target.closest(TOGGLE_IGNORE_SELECTOR)) {
                return;
              }
              onToggleExpanded(group.key);
            };
            return (
              <section key={group.key} className="review-projects-page__row-card">
                <div
                  className="review-projects-page__row-grid review-projects-page__row-grid--request"
                  onClick={onCardToggleClick}
                >
                  <div className="review-projects-page__project">
                    <div className="review-projects-page__id-row">
                      {canSelectProjects ? (
                        <SelectionCheckbox
                          className="review-projects-page__select--request-group"
                          checked={allSelectedInGroup}
                          indeterminate={partiallySelectedInGroup}
                          disabled={adminControls?.isSaving || visibleGroupProjectIds.length === 0}
                          ariaLabel={`Select all projects in ${group.name}`}
                          onChange={() => {
                            const shouldSelect = !allSelectedInGroup;
                            if (adminControls?.onSetProjectSelection) {
                              adminControls.onSetProjectSelection(
                                visibleGroupProjectIds,
                                shouldSelect,
                              );
                              return;
                            }
                            visibleGroupProjectIds.forEach((projectId) => {
                              const isSelected = selectedProjectIdSet.has(projectId);
                              if (isSelected !== shouldSelect) {
                                adminControls?.onToggleProjectSelection(projectId);
                              }
                            });
                          }}
                        />
                      ) : null}
                      <span className="review-projects-page__request-toggle">
                        <span className="review-projects-page__project-name">{group.name}</span>
                      </span>
                      <span className="review-projects-page__request-secondary">
                        {group.requestId != null ? (
                          <button
                            type="button"
                            className="review-projects-page__request-id review-projects-page__request-id-button"
                            onClick={() => onFilterByRequest(group.requestId as number)}
                          >
                            Request #{group.requestId}
                          </button>
                        ) : null}
                        {adminControls?.canEditRequest && requestEditProjectId != null ? (
                          <span className="review-projects-page__request-dot" aria-hidden="true">
                            ·
                          </span>
                        ) : null}
                        {adminControls?.canEditRequest && requestEditProjectId != null ? (
                          <Link
                            to={buildReviewProjectDetailPath(
                              requestEditProjectId,
                              reviewProjectsSessionKey,
                              { requestDetails: true, requestSource: 'list' },
                            )}
                            className="review-projects-page__request-link review-projects-page__link"
                          >
                            Edit
                          </Link>
                        ) : null}
                        {group.requestId != null && adminControls?.onRecomputeRequestStats ? (
                          <span className="review-projects-page__request-dot" aria-hidden="true">
                            ·
                          </span>
                        ) : null}
                        {group.requestId != null && adminControls?.onRecomputeRequestStats ? (
                          <button
                            type="button"
                            className="review-projects-page__request-link review-projects-page__request-action"
                            data-no-toggle="true"
                            disabled={adminControls?.isSaving}
                            onClick={(event) => {
                              event.stopPropagation();
                              adminControls?.onRecomputeRequestStats?.(group.requestId as number);
                            }}
                            title="Recompute decided counts for this request"
                          >
                            {adminControls?.recomputingRequestId === group.requestId
                              ? 'Repairing'
                              : 'Repair count'}
                          </button>
                        ) : null}
                      </span>
                    </div>
                  </div>
                  <div className="review-projects-page__counts">
                    <CountsInline words={averageWordCount} strings={averageStringCount} />
                  </div>
                  <div className="review-projects-page__type">
                    <Pill className={`review-projects-page__type-pill ${typeBadge.className}`}>
                      {typeBadge.label}
                    </Pill>
                  </div>
                  <div className="review-projects-page__meta">
                    {group.dueDate ? (
                      <span
                        className={
                          isGroupPastDue ? 'review-projects-page__due-date--overdue' : undefined
                        }
                        title={buildDueDateTitle(group.dueDate, true)}
                      >
                        Earliest due* {formatDateTime(group.dueDate)}
                      </span>
                    ) : null}
                    {group.createdByUsername || group.assignedPmUsername ? (
                      <span className="review-projects-page__request-meta-inline">
                        {group.createdByUsername ? (
                          <span
                            className="review-projects-page__request-created-by"
                            title={getUserTitle(group.createdByUsername)}
                          >
                            by {getCompactUserDisplayName(group.createdByUsername)}
                          </span>
                        ) : null}
                        {group.createdByUsername && group.assignedPmUsername ? (
                          <span className="review-projects-page__request-dot" aria-hidden="true">
                            ·
                          </span>
                        ) : null}
                        {canReassignPm ? (
                          <button
                            type="button"
                            className="review-projects-page__inline-action review-projects-page__request-assignee"
                            data-no-toggle="true"
                            onClick={(event) => {
                              event.stopPropagation();
                              if (group.requestId != null) {
                                openPmReassign(group);
                              }
                            }}
                            disabled={reassignMutation.isPending || group.requestId == null}
                            aria-label={
                              isTerminologyGroup
                                ? 'Reassign decider for this request'
                                : 'Reassign PM for this request'
                            }
                            title={getUserTitle(group.assignedPmUsername) ?? 'Unassigned'}
                          >
                            {isTerminologyGroup ? 'Decider' : 'PM'}{' '}
                            {getCompactUserDisplayName(group.assignedPmUsername)}
                          </button>
                        ) : (
                          <span
                            className="review-projects-page__request-assignee"
                            title={getUserTitle(group.assignedPmUsername)}
                          >
                            {isTerminologyGroup ? 'Decider' : 'PM'}{' '}
                            {getCompactUserDisplayName(group.assignedPmUsername)}
                          </span>
                        )}
                      </span>
                    ) : null}
                  </div>
                  <div className="review-projects-page__locales">
                    {isTerminologyGroup ? (
                      <span className="review-projects-page__request-locale-count">
                        {getTerminologyGroupSummary(group)}
                      </span>
                    ) : (
                      <span className="review-projects-page__request-locale-count">
                        {group.localeTags.length.toLocaleString()} locale
                        {group.localeTags.length === 1 ? '' : 's'}
                      </span>
                    )}
                  </div>
                  <div
                    className="review-projects-page__progress review-projects-page__progress-tooltip"
                    data-tooltip={
                      terminologyProgress != null
                        ? terminologyProgress.pmProgressTitle
                        : `${completedLanguages} of ${totalLanguages} locales complete`
                    }
                    aria-label={
                      terminologyProgress != null
                        ? terminologyProgress.pmProgressTitle
                        : `${completedLanguages} of ${totalLanguages} locales complete`
                    }
                  >
                    <div className="review-projects-page__progress-bar">
                      <div
                        className="review-projects-page__progress-fill"
                        style={{
                          width: terminologyProgress?.pmPercentWidth ?? percentWidth,
                        }}
                        aria-hidden
                      />
                    </div>
                    <div className="review-projects-page__progress-meta">
                      <div className="review-projects-page__progress-percent">
                        {terminologyProgress != null
                          ? terminologyProgress.pmProgressLabel
                          : completionLabel}
                      </div>
                      {terminologyProgress != null ? (
                        <div
                          className="review-projects-page__progress-detail review-projects-page__progress-tooltip"
                          data-tooltip={terminologyProgress.specialistProgressTitle}
                          aria-label={terminologyProgress.specialistProgressTitle}
                        >
                          Advisors {terminologyProgress.specialistCompletionLabel}
                        </div>
                      ) : null}
                    </div>
                  </div>
                </div>
                {isExpanded ? (
                  <div className="review-projects-page__request-projects">
                    {visibleProjects.length === 0 ? (
                      <div className="review-projects-page__request-projects-empty">
                        No projects match the current project status or project completion filter.
                      </div>
                    ) : null}
                    {visibleProjects.map((project) => {
                      const isSelected = selectedProjectIdSet.has(project.id);
                      const isTerminology = isTerminologyProject(project);
                      const projectProgressDoneLabel = getProjectProgressDoneLabel();
                      const {
                        decided: projectDecided,
                        total: projectTotal,
                        percentWidth: projectPercentWidth,
                        percentLabel: projectPercentLabel,
                      } = getProgressMetrics(project.decidedWordCount, project.wordCount ?? 0);
                      const translatorAssignmentAction = getTranslatorAssignmentAction(
                        project,
                        assignmentControls,
                      );
                      const canUpdateTranslatorAssignment = translatorAssignmentAction !== 'none';
                      const isTranslatorClaimAction = translatorAssignmentAction === 'claim';
                      return (
                        <div key={project.id} className="review-projects-page__request-project-row">
                          {canSelectProjects ? (
                            <SelectionCheckbox
                              className="review-projects-page__select--request-row"
                              checked={isSelected}
                              disabled={adminControls?.isSaving}
                              ariaLabel={`Select review project ${project.id}`}
                              onChange={() => adminControls?.onToggleProjectSelection(project.id)}
                            />
                          ) : null}
                          <Link
                            to={buildReviewProjectDetailPath(project.id, reviewProjectsSessionKey)}
                            className="review-projects-page__request-project-link review-projects-page__link"
                          >
                            <div className="review-projects-page__request-project-locale">
                              {isTerminology ? (
                                <Pill className="review-projects-page__type-pill">
                                  {getTerminologyProjectPhaseLabel(project)}
                                </Pill>
                              ) : project.localeTag ? (
                                <>
                                  <LocalePill
                                    className="review-projects-page__pill review-projects-page__pill--locale"
                                    bcp47Tag={project.localeTag}
                                    labelMode="tag"
                                  />
                                  <span className="review-projects-page__request-project-locale-name">
                                    {resolveLocaleDisplayName(project.localeTag) ||
                                      project.localeTag}
                                  </span>
                                </>
                              ) : (
                                <span className="review-projects-page__muted">No locale</span>
                              )}
                            </div>
                            <div className="review-projects-page__request-project-id">
                              <span className="review-projects-page__project-info-id">
                                #{project.id}
                              </span>
                            </div>
                            {isTerminology && project.terminologyPhase === 'PM_RESOLUTION' ? (
                              <div
                                className="review-projects-page__request-project-translator"
                                title={getUserTitle(project.assignedPmUsername)}
                              >
                                {getTerminologyProjectAssigneeLabel(project)}
                              </div>
                            ) : canUpdateTranslatorAssignment ? (
                              <span
                                role="button"
                                tabIndex={0}
                                className="review-projects-page__inline-action review-projects-page__request-project-translator"
                                data-no-toggle="true"
                                onClick={(event) => {
                                  event.preventDefault();
                                  event.stopPropagation();
                                  if (!reassignMutation.isPending) {
                                    openTranslatorReassign(project);
                                  }
                                }}
                                onKeyDown={(event) => {
                                  if (event.key !== 'Enter' && event.key !== ' ') {
                                    return;
                                  }
                                  event.preventDefault();
                                  event.stopPropagation();
                                  if (!reassignMutation.isPending) {
                                    openTranslatorReassign(project);
                                  }
                                }}
                                aria-disabled={reassignMutation.isPending}
                                aria-label={
                                  isTranslatorClaimAction
                                    ? isTerminology
                                      ? 'Claim advisor'
                                      : 'Claim translator'
                                    : isTerminology
                                      ? 'Reassign advisor'
                                      : 'Reassign translator'
                                }
                                title={
                                  isTranslatorClaimAction
                                    ? `Claim ${isTerminology ? 'advisor' : 'translator'} assignment`
                                    : (getUserTitle(project.assignedTranslatorUsername) ??
                                      'Unassigned')
                                }
                              >
                                {isTranslatorClaimAction
                                  ? 'Claim'
                                  : isTerminology
                                    ? getTerminologyProjectAssigneeLabel(project)
                                    : getCompactUserDisplayName(project.assignedTranslatorUsername)}
                              </span>
                            ) : (
                              <div
                                className="review-projects-page__request-project-translator"
                                title={getUserTitle(project.assignedTranslatorUsername)}
                              >
                                {isTerminology
                                  ? getTerminologyProjectAssigneeLabel(project)
                                  : getCompactUserDisplayName(project.assignedTranslatorUsername)}
                              </div>
                            )}
                            <div className="review-projects-page__request-project-counts">
                              <CountsInline
                                words={project.wordCount ?? null}
                                strings={project.textUnitCount ?? null}
                              />
                            </div>
                            <div
                              className="review-projects-page__request-project-progress review-projects-page__progress-tooltip"
                              data-tooltip={`${formatNumber(projectDecided)} of ${formatNumber(projectTotal)} ${projectProgressDoneLabel}`}
                              aria-label={`${formatNumber(projectDecided)} of ${formatNumber(projectTotal)} ${projectProgressDoneLabel}`}
                            >
                              <div className="review-projects-page__request-project-meta">
                                {project.status === 'CLOSED' ? (
                                  <Pill className="review-projects-page__status-pill status-closed">
                                    {REVIEW_PROJECT_STATUS_LABELS[project.status]}
                                  </Pill>
                                ) : null}
                              </div>
                              <div className="review-projects-page__progress-bar">
                                <div
                                  className="review-projects-page__progress-fill"
                                  style={{ width: projectPercentWidth }}
                                  aria-hidden
                                />
                              </div>
                              <span className="review-projects-page__progress-percent">
                                {projectPercentLabel} {projectProgressDoneLabel}
                              </span>
                            </div>
                          </Link>
                        </div>
                      );
                    })}
                  </div>
                ) : null}
              </section>
            );
          })}
        </div>
      </div>
      <Modal
        open={reassignTarget != null}
        size="md"
        className="review-projects-page__reassign-dialog"
        ariaLabel={
          reassignTarget?.kind === 'pm'
            ? isTerminologyPmReassignTarget
              ? 'Reassign request decider'
              : 'Reassign request PM'
            : `${isTranslatorClaimTarget ? 'Claim' : 'Reassign'} project ${translatorRoleLabel.toLowerCase()}`
        }
        onClose={closeReassignModal}
        closeOnBackdrop={!reassignMutation.isPending}
      >
        {reassignTarget ? (
          <>
            <div className="modal__title">
              {reassignTarget.kind === 'pm'
                ? isTerminologyPmReassignTarget
                  ? 'Reassign decider'
                  : 'Reassign PM'
                : `${isTranslatorClaimTarget ? 'Claim' : 'Reassign'} ${translatorRoleLabel}`}
            </div>
            <div className="modal__body review-projects-page__reassign-modal">
              <div className="review-projects-page__reassign-modal-line">
                {reassignTarget.kind === 'pm' ? (
                  <>
                    <span className="review-projects-page__reassign-modal-label">Request</span>
                    <span className="review-projects-page__reassign-modal-value">
                      {reassignTarget.requestName}
                      {reassignTarget.requestId != null ? ` (#${reassignTarget.requestId})` : ''}
                    </span>
                  </>
                ) : (
                  <>
                    <span className="review-projects-page__reassign-modal-label">Project</span>
                    <span className="review-projects-page__reassign-modal-value">
                      #{reassignTarget.project.id}
                      {reassignTarget.project.localeTag
                        ? ` · ${reassignTarget.project.localeTag}`
                        : ''}
                    </span>
                  </>
                )}
              </div>
              {hasMixedTeamsForPmTarget ? (
                <div className="review-projects-page__reassign-modal-error">
                  {isTerminologyReassignTarget
                    ? 'Decider reassignment is disabled for mixed review teams. Reassign per project for now.'
                    : 'PM reassignment is disabled for mixed assignment pools. Reassign per project for now.'}
                </div>
              ) : activeTeamId == null ? (
                <div className="review-projects-page__reassign-modal-error">
                  {isTerminologyReassignTarget
                    ? 'No review team is assigned.'
                    : 'No assignment pool is available.'}
                </div>
              ) : isTranslatorClaimTarget ? (
                <div className="review-projects-page__reassign-modal-help">
                  This will assign the project to you.
                </div>
              ) : reassignLoadError ? (
                <div className="review-projects-page__reassign-modal-error">
                  {reassignLoadError}
                </div>
              ) : (
                <>
                  <div className="review-projects-page__reassign-modal-field">
                    <SingleSelectDropdown<number>
                      label={
                        reassignTarget.kind === 'pm'
                          ? isTerminologyPmReassignTarget
                            ? 'Decider'
                            : 'Project manager'
                          : translatorRoleLabel
                      }
                      options={reassignOptions}
                      value={reassignDraftUserId}
                      onChange={(next) => {
                        setReassignDraftUserId(next);
                        setReassignError(null);
                      }}
                      placeholder={
                        reassignTarget.kind === 'pm'
                          ? isTerminologyPmReassignTarget
                            ? 'Select decider'
                            : 'Select PM'
                          : `Select ${translatorRoleLabel.toLowerCase()}`
                      }
                      noneLabel={
                        reassignTarget.kind === 'pm'
                          ? isTerminologyPmReassignTarget
                            ? 'No decider'
                            : 'No PM'
                          : `No ${translatorRoleLabel.toLowerCase()}`
                      }
                      buttonAriaLabel={
                        reassignTarget.kind === 'pm'
                          ? isTerminologyPmReassignTarget
                            ? 'Select decider'
                            : 'Select project manager'
                          : `Select ${translatorRoleLabel.toLowerCase()}`
                      }
                      footerAction={{
                        label: reassignShowAllAssignees ? defaultScopeLabel : showAllAssigneesLabel,
                        onClick: () => setReassignShowAllAssignees((value) => !value),
                        disabled: reassignMutation.isPending,
                      }}
                    />
                  </div>
                  {reassignTarget.kind === 'pm' ? (
                    <div className="review-projects-page__reassign-modal-help">
                      {isTerminologyPmReassignTarget
                        ? 'Applies to all advisor and decider rows in this terminology request.'
                        : 'Applies to all locale projects in this request.'}
                    </div>
                  ) : null}
                </>
              )}
              {reassignError ? (
                <div className="review-projects-page__reassign-modal-error">{reassignError}</div>
              ) : null}
            </div>
            <div className="modal__actions">
              <button
                type="button"
                className="modal__button"
                onClick={closeReassignModal}
                disabled={reassignMutation.isPending}
              >
                Cancel
              </button>
              <button
                type="button"
                className="modal__button modal__button--primary"
                onClick={() => {
                  if (!canSaveReassign) {
                    return;
                  }
                  void reassignMutation.mutateAsync();
                }}
                disabled={!canSaveReassign || reassignLoadError != null}
              >
                {reassignMutation.isPending
                  ? 'Saving…'
                  : isTranslatorClaimTarget
                    ? 'Claim'
                    : 'Save'}
              </button>
            </div>
          </>
        ) : null}
      </Modal>
    </div>
  );
}

export function ReviewProjectsPageView({
  status,
  errorMessage,
  errorOnRetry,
  projects,
  requestGroups,
  filters,
  requestFilter,
  canCreate = true,
  adminControls,
  assignmentControls,
  displayMode = 'list',
  canUseRequestMode = false,
  onDisplayModeChange,
  expandedRequestKey,
  onExpandedRequestKeyChange,
  reviewProjectsSessionKey,
}: Props) {
  const effectiveDisplayMode = canUseRequestMode ? displayMode : 'list';
  const scrollElementRef = useRef<HTMLDivElement>(null);
  const getItemKey = useCallback((index: number) => projects[index]?.id ?? index, [projects]);
  const groupedRequestRows = useMemo(
    () => requestGroups ?? buildRequestGroups(projects),
    [projects, requestGroups],
  );
  const [localExpandedRequestKey, setLocalExpandedRequestKey] = useState<string | null>(null);
  const effectiveExpandedRequestKey =
    expandedRequestKey !== undefined ? expandedRequestKey : localExpandedRequestKey;
  const setExpandedRequestKey = onExpandedRequestKeyChange ?? setLocalExpandedRequestKey;
  const hasResults =
    effectiveDisplayMode === 'requests' ? groupedRequestRows.length > 0 : projects.length > 0;

  const estimateSize = useCallback(
    () =>
      getRowHeightPx({
        element: scrollElementRef.current,
        cssVariable: '--review-projects-row-height',
        defaultRem: 7.5,
      }),
    [],
  );

  const {
    items: virtualItems,
    totalSize,
    measureElement,
  } = useVirtualRows<HTMLDivElement>({
    count: projects.length,
    getItemKey,
    estimateSize,
    getScrollElement: () => scrollElementRef.current,
    overscan: 8,
  });

  const { getRowRef } = useMeasuredRowRefs<number, HTMLDivElement>({ measureElement });

  const totalWords = useMemo(
    () => getAverageCount(projects.map((project) => project.wordCount)),
    [projects],
  );

  const totalStrings = useMemo(
    () => getAverageCount(projects.map((project) => project.textUnitCount)),
    [projects],
  );

  useEffect(() => {
    if (requestFilter?.requestId == null) {
      return;
    }
    const requestKey = `request:${requestFilter.requestId}`;
    setExpandedRequestKey(requestKey);
  }, [requestFilter?.requestId, setExpandedRequestKey]);

  const handleToggleRequestGroup = useCallback(
    (key: string) => {
      setExpandedRequestKey(effectiveExpandedRequestKey === key ? null : key);
    },
    [effectiveExpandedRequestKey, setExpandedRequestKey],
  );

  const handleFilterByRequest = useCallback(
    (requestId: number) => {
      filters.onSearchFieldChange('requestId');
      filters.onSearchTypeChange('exact');
      filters.onSearchChange(String(requestId));
    },
    [filters],
  );

  if (status === 'loading') {
    return <LoadingState />;
  }

  if (status === 'error') {
    return <ErrorState message={errorMessage} onRetry={errorOnRetry} />;
  }

  return (
    <div className="review-projects-page">
      {requestFilter && requestFilter.requestId !== null ? (
        <div className="review-projects-page__notice">
          <span className="review-projects-page__notice-text">
            Showing projects from request #{requestFilter.requestId}
          </span>
          <button
            type="button"
            className="review-projects-page__notice-clear"
            onClick={requestFilter.onClear}
          >
            Clear
          </button>
        </div>
      ) : null}
      <FilterControls filters={filters} canCreate={canCreate} displayMode={effectiveDisplayMode} />
      {hasResults ? (
        <SummaryBar
          resultCount={
            effectiveDisplayMode === 'requests' ? groupedRequestRows.length : projects.length
          }
          totalWords={totalWords}
          totalStrings={totalStrings}
          showModeToggle={canUseRequestMode}
          displayMode={effectiveDisplayMode}
          onDisplayModeChange={onDisplayModeChange}
        />
      ) : null}
      {hasResults && adminControls && adminControls.enabled ? (
        <AdminBar adminControls={adminControls} visibleCount={projects.length} />
      ) : null}
      {effectiveDisplayMode === 'requests' ? (
        <RequestGroupsSection
          groups={groupedRequestRows}
          expandedKey={effectiveExpandedRequestKey}
          onToggleExpanded={handleToggleRequestGroup}
          onFilterByRequest={handleFilterByRequest}
          adminControls={adminControls}
          assignmentControls={assignmentControls}
          projectStatusFilter={filters.projectStatusValue}
          projectCompletionFilter={filters.projectCompletionValue}
          reviewProjectsSessionKey={reviewProjectsSessionKey}
        />
      ) : (
        <ContentSection
          projects={projects}
          rowsParentRef={scrollElementRef}
          virtualItems={virtualItems}
          totalSize={totalSize}
          getRowRef={getRowRef}
          adminControls={adminControls}
          assignmentControls={assignmentControls}
          reviewProjectsSessionKey={reviewProjectsSessionKey}
        />
      )}
    </div>
  );
}
