import { useInfiniteQuery } from '@tanstack/react-query';
import { useCallback, useEffect, useRef, useState } from 'react';

import {
  type ConfigurationHistoryItem,
  configurationHistoryQueryKey,
  fetchConfigurationHistory,
  fetchIntegrityConfigurationHistory,
  integrityConfigurationHistoryQueryKey,
} from '../../api/configuration-history';
import type { IntegrityCheckerConfigurationUpdate } from '../../api/integrity-checker-configurations';
import type { RepositorySettingsUpdate } from '../../api/repository-settings';
import { Modal } from '../../components/Modal';
import { formatLocalDateTime } from '../../utils/dateTime';
import {
  getHistoryRestore,
  getIntegrityConfigurationRestore,
  isIntegrityRules,
  sameIntegrityRules,
} from './configuration-history-restore';

const FIELDS: Record<string, string> = {
  targetLocaleTags: 'Translation locale override',
  effectiveTargetLocaleTags: 'Effective translation locales',
  contextMode: 'Translation context',
  generationExcludedLocaleTags: 'Generation exclusion override',
  effectiveGenerationExcludedLocaleTags: 'Effective generation exclusions',
  localeTags: 'Global translation locales',
  integrityCheckerConfigurationId: 'Integrity checker configuration',
  integrityCheckerRules: 'Effective integrity checkers',
  name: 'Name',
  rules: 'Integrity checkers',
};

const ACTIONS: Record<string, string> = {
  SETTINGS_UPDATED: 'Repository settings updated',
  TARGET_LOCALES_UPDATED: 'Translation locales updated',
  TRANSLATION_CONTEXT_UPDATED: 'Translation context updated',
  GENERATION_EXCLUSIONS_UPDATED: 'Generation exclusions updated',
  GLOBAL_LOCALES_UPDATED: 'Global translation locales updated',
  GLOBAL_LOCALES_APPLIED: 'Global translation locales applied',
  GLOBAL_LOCALES_INHERITED: 'Global translation locales inherited',
  GLOBAL_GENERATION_EXCLUSIONS_UPDATED: 'Global generation exclusions updated',
  GLOBAL_GENERATION_EXCLUSIONS_INHERITED: 'Global generation exclusions inherited',
  INTEGRITY_CONFIGURATION_CREATED: 'Integrity configuration created',
  INTEGRITY_CONFIGURATION_UPDATED: 'Integrity configuration updated',
};

function describeValue(
  key: string,
  value: unknown,
  snapshot: Record<string, unknown>,
  configurationNames?: ReadonlyMap<number, string>,
): string {
  if (value === undefined) return 'Not recorded';
  if (key === 'name') return typeof value === 'string' ? value : 'Unavailable';
  if (key === 'integrityCheckerConfigurationId') {
    if (value === null) return 'Repository-specific checkers';
    if (typeof value !== 'number') return 'Unavailable';
    return typeof snapshot.integrityCheckerConfigurationName === 'string'
      ? snapshot.integrityCheckerConfigurationName
      : (configurationNames?.get(value) ?? `Configuration #${value}`);
  }
  if (key === 'rules' || key === 'integrityCheckerRules') {
    if (!isIntegrityRules(value)) return 'Unavailable';
    return value.length
      ? value
          .map((rule) => `${rule.assetExtension || '(no extension)'}: ${rule.integrityCheckerType}`)
          .join('\n')
      : 'None';
  }
  if (key === 'contextMode') {
    if (value === null) return 'Use server default';
    if (typeof value !== 'string') return 'Unavailable';
    return (
      (
        {
          USAGES: 'Shared usage paths within this asset',
          ASSET: 'Same asset',
          ID_PREFIX: 'Shared ID prefix within this asset',
          NONE: 'No related strings',
        } as Record<string, string>
      )[value] ?? 'Unavailable'
    );
  }
  if (value === null)
    return key === 'generationExcludedLocaleTags' ? 'Use global exclusions' : 'Use global locales';
  if (Array.isArray(value) && value.every((tag: unknown) => typeof tag === 'string')) {
    return value.length ? value.join(', ') : 'None';
  }
  return 'Unavailable';
}

function sameValue(before: unknown, after: unknown) {
  if (isIntegrityRules(before) && isIntegrityRules(after)) return sameIntegrityRules(before, after);
  if (Array.isArray(before) && Array.isArray(after)) {
    return before.length === after.length && before.every((value) => after.includes(value));
  }
  return before === after;
}

function ChangesTable({
  keys,
  before,
  after,
  repositoryId,
  configurationNames,
  preview = false,
}: {
  keys: string[];
  before: Record<string, unknown>;
  after: Record<string, unknown>;
  repositoryId?: number;
  configurationNames?: ReadonlyMap<number, string>;
  preview?: boolean;
}) {
  return (
    <div className="settings-history__table-scroll">
      <table
        className="settings-history__diff"
        aria-label={preview ? 'Restore preview' : 'Configuration changes'}
      >
        <thead>
          <tr>
            <th scope="col">Setting</th>
            <th scope="col">{preview ? 'Current draft' : 'Before'}</th>
            <th scope="col">{preview ? 'Restored values' : 'After'}</th>
          </tr>
        </thead>
        <tbody>
          {keys.map((key) => (
            <tr key={key}>
              <th scope="row">
                {key === 'targetLocaleTags' && repositoryId === undefined
                  ? 'Global translation locales'
                  : FIELDS[key]}
              </th>
              <td className="settings-history__diff-before">
                {describeValue(key, before[key], before, configurationNames)}
              </td>
              <td className="settings-history__diff-after">
                {describeValue(key, after[key], after, configurationNames)}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function ConfigurationHistory({
  repositoryId,
  repositoryNames,
  currentValues,
  onRestore,
  restoreDisabled = false,
  hasUnsavedChanges = false,
  configurationNames,
}: {
  repositoryId?: number;
  repositoryNames?: ReadonlyMap<number, string>;
  currentValues: Partial<RepositorySettingsUpdate>;
  onRestore: (values: Partial<RepositorySettingsUpdate>) => void;
  restoreDisabled?: boolean;
  hasUnsavedChanges?: boolean;
  configurationNames?: ReadonlyMap<number, string>;
}) {
  const displayValues = (values: Partial<RepositorySettingsUpdate>): Record<string, unknown> => {
    const { integrityCheckers, ...other } = values;
    return {
      ...other,
      ...(integrityCheckers
        ? { integrityCheckerConfigurationId: integrityCheckers.configurationId }
        : {}),
    };
  };
  return (
    <ConfigurationHistoryDialog
      repositoryId={repositoryId}
      repositoryNames={repositoryNames}
      configurationNames={configurationNames}
      currentValues={currentValues}
      onRestore={onRestore}
      restoreDisabled={restoreDisabled}
      hasUnsavedChanges={hasUnsavedChanges}
      getRestore={(item) => getHistoryRestore(item, repositoryId)}
      displayValues={displayValues}
    />
  );
}

export function IntegrityConfigurationHistory({
  configurationId,
  currentValues,
  onRestore,
  restoreDisabled = false,
  hasUnsavedChanges = false,
}: {
  configurationId: number;
  currentValues: IntegrityCheckerConfigurationUpdate;
  onRestore: (values: Partial<IntegrityCheckerConfigurationUpdate>) => void;
  restoreDisabled?: boolean;
  hasUnsavedChanges?: boolean;
}) {
  return (
    <ConfigurationHistoryDialog
      key={configurationId}
      configurationId={configurationId}
      currentValues={currentValues}
      onRestore={onRestore}
      restoreDisabled={restoreDisabled}
      hasUnsavedChanges={hasUnsavedChanges}
      getRestore={getIntegrityConfigurationRestore}
      displayValues={(values) => ({ ...values })}
    />
  );
}

function ConfigurationHistoryDialog<T extends object>({
  repositoryId,
  configurationId,
  repositoryNames,
  configurationNames,
  currentValues,
  onRestore,
  restoreDisabled,
  hasUnsavedChanges,
  getRestore,
  displayValues,
}: {
  repositoryId?: number;
  configurationId?: number;
  repositoryNames?: ReadonlyMap<number, string>;
  configurationNames?: ReadonlyMap<number, string>;
  currentValues: T;
  onRestore: (values: T) => void;
  restoreDisabled: boolean;
  hasUnsavedChanges: boolean;
  getRestore: (item: ConfigurationHistoryItem) => {
    values: T;
    note?: string;
    unavailableReason?: string;
  };
  displayValues: (values: T) => Record<string, unknown>;
}) {
  const [open, setOpen] = useState(false);
  const [reviewItem, setReviewItem] = useState<ConfigurationHistoryItem | null>(null);
  const contentRef = useRef<HTMLDivElement>(null);
  const closeButtonRef = useRef<HTMLButtonElement>(null);
  const reviewHeadingRef = useRef<HTMLHeadingElement>(null);
  const close = useCallback(() => {
    setOpen(false);
    setReviewItem(null);
  }, []);
  const history = useInfiniteQuery({
    queryKey:
      configurationId === undefined
        ? configurationHistoryQueryKey(repositoryId)
        : integrityConfigurationHistoryQueryKey(configurationId),
    initialPageParam: undefined as number | undefined,
    queryFn: ({ pageParam }) =>
      configurationId === undefined
        ? fetchConfigurationHistory(repositoryId, pageParam)
        : fetchIntegrityConfigurationHistory(configurationId, pageParam),
    getNextPageParam: (page) => page.nextBeforeId ?? undefined,
    staleTime: 30_000,
    enabled: open,
  });
  const items = history.data?.pages.flatMap((page) => page.items) ?? [];
  const reviewPlan = reviewItem ? getRestore(reviewItem) : null;
  const cannotRestore = restoreDisabled || history.isFetching;

  useEffect(() => {
    if (!open) return;
    const previousFocus = document.activeElement;
    const containKeyboardFocus = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        event.preventDefault();
        event.stopPropagation();
        close();
        return;
      }
      if (event.key !== 'Tab') return;
      const controls = Array.from(
        contentRef.current?.querySelectorAll<HTMLElement>(
          'button:enabled, a[href], input:enabled, select:enabled, textarea:enabled, [tabindex]:not([tabindex="-1"])',
        ) ?? [],
      );
      const first = controls[0];
      const last = controls[controls.length - 1];
      if (!first) {
        event.preventDefault();
      } else if (
        !contentRef.current?.contains(document.activeElement) ||
        (event.shiftKey && document.activeElement === first) ||
        (!event.shiftKey && document.activeElement === last)
      ) {
        event.preventDefault();
        (event.shiftKey ? last : first).focus();
      }
    };
    document.addEventListener('keydown', containKeyboardFocus, true);
    return () => {
      document.removeEventListener('keydown', containKeyboardFocus, true);
      if (previousFocus instanceof HTMLElement && previousFocus.isConnected) previousFocus.focus();
    };
  }, [open, close]);

  useEffect(() => {
    if (!open) return;
    if (reviewItem) reviewHeadingRef.current?.focus();
    else closeButtonRef.current?.focus();
  }, [open, reviewItem]);

  return (
    <>
      <div className="settings-actions">
        <button
          type="button"
          className="settings-button settings-button--ghost"
          onClick={() => setOpen(true)}
        >
          View history
        </button>
      </div>
      <Modal
        open={open}
        size="xl"
        ariaLabel="Configuration history"
        className="settings-history-modal"
        closeOnBackdrop
        onClose={close}
      >
        <div className="settings-history-modal__content" ref={contentRef}>
          <div className="modal__header settings-history-modal__header">
            <h2 className="modal__title">Configuration history</h2>
            <button
              type="button"
              className="modal__button"
              aria-label="Close history"
              ref={closeButtonRef}
              onClick={close}
            >
              Close
            </button>
          </div>
          <div className="settings-history-modal__body">
            {reviewItem && reviewPlan ? (
              <section aria-labelledby="configuration-history-restore-heading">
                <h3 id="configuration-history-restore-heading" ref={reviewHeadingRef} tabIndex={-1}>
                  Review previous values
                </h3>
                <p className="settings-hint">
                  Before {ACTIONS[reviewItem.action]?.toLowerCase() ?? 'this change'} ·{' '}
                  {formatLocalDateTime(reviewItem.createdDate)}
                </p>
                <p className="settings-hint">
                  These values will fill your draft. Save changes to apply them.
                </p>
                {hasUnsavedChanges ? (
                  <p className="settings-hint">
                    Matching fields in your unsaved draft will be replaced. Other draft fields will
                    be preserved.
                  </p>
                ) : null}
                {reviewPlan.note ? <p className="settings-hint">{reviewPlan.note}</p> : null}
                {reviewPlan.unavailableReason ? (
                  <p className="settings-hint">{reviewPlan.unavailableReason}</p>
                ) : null}
                <ChangesTable
                  keys={Object.keys(displayValues(reviewPlan.values))}
                  before={displayValues(currentValues)}
                  after={displayValues(reviewPlan.values)}
                  repositoryId={repositoryId}
                  configurationNames={configurationNames}
                  preview
                />
                <div className="settings-actions settings-history__review-actions">
                  <button
                    type="button"
                    className="settings-button settings-button--ghost"
                    onClick={() => setReviewItem(null)}
                  >
                    Back to history
                  </button>
                  <button
                    type="button"
                    className="settings-button settings-button--primary"
                    disabled={
                      cannotRestore ||
                      Boolean(reviewPlan.unavailableReason) ||
                      Object.keys(reviewPlan.values).length === 0
                    }
                    onClick={() => {
                      onRestore(reviewPlan.values);
                      close();
                    }}
                  >
                    Use these values
                  </button>
                </div>
              </section>
            ) : (
              <>
                <p className="settings-hint">
                  History starts when configuration history was enabled. Earlier changes are not
                  available.
                </p>
                {history.isLoading ? (
                  <p className="settings-hint" role="status">
                    Loading history…
                  </p>
                ) : null}
                {history.isError ? (
                  <div className="settings-field">
                    <p className="settings-hint is-error" role="alert">
                      {history.error.message}
                    </p>
                    <button
                      type="button"
                      className="settings-button settings-button--ghost"
                      disabled={history.isFetching}
                      onClick={() =>
                        void (history.isFetchNextPageError
                          ? history.fetchNextPage()
                          : history.refetch())
                      }
                    >
                      Retry history
                    </button>
                  </div>
                ) : null}
                {history.data && items.length === 0 ? (
                  <p className="settings-hint">No configuration changes recorded yet.</p>
                ) : null}
                {items.length > 0 ? (
                  <ol className="settings-history__list">
                    {items.map((item) => {
                      const changedKeys = Object.keys(FIELDS).filter(
                        (key) =>
                          !sameValue(item.before?.[key], item.after?.[key]) ||
                          (key === 'integrityCheckerConfigurationId' &&
                            item.before?.integrityCheckerConfigurationName !==
                              item.after?.integrityCheckerConfigurationName),
                      );
                      const restore = getRestore(item);
                      const repositoryIds = item.after?.repositoryIds as number[] | undefined;
                      return (
                        <li className="settings-history__entry" key={item.id}>
                          <strong>{ACTIONS[item.action] ?? 'Configuration updated'}</strong>
                          <p className="settings-hint">
                            {item.createdBy ?? 'System'} ·{' '}
                            <time dateTime={item.createdDate}>
                              {formatLocalDateTime(item.createdDate)}
                            </time>
                          </p>
                          {Array.isArray(repositoryIds) && repositoryIds.length > 0 ? (
                            <p className="settings-hint">
                              Affected repositories:{' '}
                              {repositoryIds
                                .map((id) => repositoryNames?.get(id) ?? `Repository #${id}`)
                                .join(', ')}
                            </p>
                          ) : null}
                          {changedKeys.length > 0 ? (
                            <ChangesTable
                              keys={changedKeys}
                              before={item.before ?? {}}
                              after={item.after ?? {}}
                              repositoryId={repositoryId}
                              configurationNames={configurationNames}
                            />
                          ) : null}
                          {restore.unavailableReason ? (
                            <p className="settings-hint">{restore.unavailableReason}</p>
                          ) : (
                            <button
                              type="button"
                              className="settings-button settings-button--ghost settings-history__restore"
                              disabled={cannotRestore || Object.keys(restore.values).length === 0}
                              onClick={() => setReviewItem(item)}
                            >
                              Restore previous values
                            </button>
                          )}
                        </li>
                      );
                    })}
                  </ol>
                ) : null}
                {history.hasNextPage ? (
                  <button
                    type="button"
                    className="settings-button settings-button--ghost"
                    disabled={history.isFetching}
                    onClick={() => void history.fetchNextPage()}
                  >
                    {history.isFetchingNextPage ? 'Loading more…' : 'Load more'}
                  </button>
                ) : null}
              </>
            )}
          </div>
        </div>
      </Modal>
    </>
  );
}
