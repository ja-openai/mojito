import { useInfiniteQuery } from '@tanstack/react-query';
import { useCallback, useEffect, useRef, useState } from 'react';

import {
  type ConfigurationHistoryItem,
  configurationHistoryQueryKey,
  fetchConfigurationHistory,
} from '../../api/configuration-history';
import type { RepositorySettingsUpdate } from '../../api/repository-settings';
import { Modal } from '../../components/Modal';
import { formatLocalDateTime } from '../../utils/dateTime';
import { getHistoryRestore } from './configuration-history-restore';

const FIELDS: Record<string, string> = {
  targetLocaleTags: 'Translation locale override',
  effectiveTargetLocaleTags: 'Effective translation locales',
  contextMode: 'Translation context',
  generationExcludedLocaleTags: 'Generation exclusion override',
  effectiveGenerationExcludedLocaleTags: 'Effective generation exclusions',
  localeTags: 'Global translation locales',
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
};

function describeValue(key: string, value: unknown): string {
  if (value === undefined) return 'Not recorded';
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
  preview = false,
}: {
  keys: string[];
  before: Record<string, unknown>;
  after: Record<string, unknown>;
  repositoryId?: number;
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
              <td className="settings-history__diff-before">{describeValue(key, before[key])}</td>
              <td className="settings-history__diff-after">{describeValue(key, after[key])}</td>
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
}: {
  repositoryId?: number;
  repositoryNames?: ReadonlyMap<number, string>;
  currentValues: Partial<RepositorySettingsUpdate>;
  onRestore: (values: Partial<RepositorySettingsUpdate>) => void;
  restoreDisabled?: boolean;
  hasUnsavedChanges?: boolean;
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
    queryKey: configurationHistoryQueryKey(repositoryId),
    initialPageParam: undefined as number | undefined,
    queryFn: ({ pageParam }) => fetchConfigurationHistory(repositoryId, pageParam),
    getNextPageParam: (page) => page.nextBeforeId ?? undefined,
    staleTime: 30_000,
    enabled: open,
  });
  const items = history.data?.pages.flatMap((page) => page.items) ?? [];
  const reviewPlan = reviewItem ? getHistoryRestore(reviewItem, repositoryId) : null;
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
                  keys={Object.keys(reviewPlan.values)}
                  before={currentValues}
                  after={reviewPlan.values}
                  repositoryId={repositoryId}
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
                        (key) => !sameValue(item.before?.[key], item.after?.[key]),
                      );
                      const restore = getHistoryRestore(item, repositoryId);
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
