import { useInfiniteQuery } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';

import {
  configurationHistoryQueryKey,
  fetchConfigurationHistory,
  type HistoryScope,
  type SettingsSnapshot,
} from '../../api/configuration-history';
import { Modal } from '../../components/Modal';
import { formatLocalDateTime } from '../../utils/dateTime';

const fieldLabels = {
  targetLocaleTags: 'Translation locale override',
  contextMode: 'Translation context',
  generationExcludedLocaleTags: 'Generation exclusion override',
};
function describeSetting(
  field: keyof SettingsSnapshot,
  value: SettingsSnapshot[keyof SettingsSnapshot],
) {
  if (value === undefined) return 'Not recorded';
  if (Array.isArray(value)) return value.join(', ') || 'None';
  if (value === null) {
    if (field === 'contextMode') return 'No override (use global setting)';
    return field === 'generationExcludedLocaleTags'
      ? 'Use global exclusions'
      : 'Use global locales';
  }
  return {
    USAGES: 'Shared usage paths within this asset',
    ASSET: 'Same asset',
    ID_PREFIX: 'Shared ID prefix within this asset',
    NONE: 'No related strings',
  }[value];
}

function SettingsDiff({
  before,
  after,
  scope,
  preview = false,
}: {
  preview?: boolean;
  before: SettingsSnapshot;
  after: SettingsSnapshot;
  scope: HistoryScope;
}) {
  const fields = Object.keys(after) as (keyof SettingsSnapshot)[];
  return (
    <div className="settings-table-wrapper">
      <table
        className="settings-table"
        aria-label={preview ? 'Restore preview' : 'Configuration changes'}
      >
        <thead>
          <tr>
            <th>Setting</th>
            <th>{preview ? 'Current draft' : 'Before'}</th>
            <th>{preview ? 'Previous value' : 'After'}</th>
          </tr>
        </thead>
        <tbody>
          {fields.map((field) => (
            <tr key={field}>
              <th scope="row">
                {scope === 'translation' && field === 'targetLocaleTags'
                  ? 'Global translation locales'
                  : scope === 'generation' && field === 'generationExcludedLocaleTags'
                    ? 'Global generation exclusions'
                    : fieldLabels[field]}
              </th>
              <td>{describeSetting(field, before[field])}</td>
              <td>{describeSetting(field, after[field])}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function ConfigurationHistory({
  scope,
  currentValues,
  onRestore,
  restoreDisabled,
}: {
  scope: HistoryScope;
  currentValues: SettingsSnapshot;
  onRestore: (values: SettingsSnapshot) => void;
  restoreDisabled: boolean;
}) {
  const [open, setOpen] = useState(false);
  const [reviewId, setReviewId] = useState<number | null>(null);
  const reviewHeading = useRef<HTMLHeadingElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const closeButton = useRef<HTMLButtonElement>(null);
  const history = useInfiniteQuery({
    queryKey: configurationHistoryQueryKey(scope),
    initialPageParam: undefined as number | undefined,
    queryFn: ({ pageParam }) => fetchConfigurationHistory(scope, pageParam),
    getNextPageParam: (page) => page.nextBeforeId ?? undefined,
    enabled: open,
  });
  useEffect(() => {
    if (reviewId !== null) reviewHeading.current?.focus();
    else if (open) closeButton.current?.focus();
  }, [open, reviewId]);

  function close() {
    setReviewId(null);
    setOpen(false);
    trigger.current?.focus();
  }
  const items = history.data?.pages.flatMap((page) => page.items) ?? [];
  const review = items.find((item) => item.id === reviewId);
  const values = review?.before;
  return (
    <>
      <div className="settings-actions">
        <button
          type="button"
          ref={trigger}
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
        onClose={close}
        closeOnBackdrop
      >
        <div
          onKeyDown={(event) => {
            if (event.key === 'Escape') {
              event.preventDefault();
              close();
            }
            if (event.key === 'Tab') {
              const buttons =
                event.currentTarget.querySelectorAll<HTMLButtonElement>('button:enabled');
              const first = buttons[0];
              const last = buttons[buttons.length - 1];
              if (event.shiftKey && document.activeElement === first) {
                event.preventDefault();
                last.focus();
              }
              if (!event.shiftKey && document.activeElement === last) {
                event.preventDefault();
                first.focus();
              }
            }
          }}
        >
          <div className="modal__header">
            <h2 className="modal__title">Configuration history</h2>
            <button
              type="button"
              ref={closeButton}
              className="modal__button"
              aria-label="Close history"
              onClick={close}
            >
              Close
            </button>
          </div>
          {values ? (
            <section>
              <h3 ref={reviewHeading} tabIndex={-1}>
                Review previous values
              </h3>
              <p className="settings-hint">
                Use these values to update your draft, then save changes to apply them.
              </p>
              {values.targetLocaleTags !== undefined && (
                <p className="settings-hint">
                  Re-added locales use their default parent and translation requirement.
                </p>
              )}
              {typeof scope === 'number' &&
                (values.targetLocaleTags === null ||
                  values.generationExcludedLocaleTags === null) && (
                  <p className="settings-hint">
                    Inherited settings will use the current global list.
                  </p>
                )}
              <SettingsDiff before={currentValues} after={values} scope={scope} preview />
              <div className="settings-actions">
                <button
                  type="button"
                  className="settings-button settings-button--ghost"
                  onClick={() => setReviewId(null)}
                >
                  Back to history
                </button>
                <button
                  type="button"
                  className="settings-button settings-button--primary"
                  disabled={restoreDisabled}
                  onClick={() => {
                    onRestore(values);
                    close();
                  }}
                >
                  Use these values
                </button>
              </div>
            </section>
          ) : (
            <>
              {history.isLoading && (
                <p className="settings-hint" role="status">
                  Loading history…
                </p>
              )}
              {history.isError && (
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
              )}
              {history.data && !items.length && (
                <p className="settings-hint">No configuration changes recorded yet.</p>
              )}
              {items.map((item) => (
                <section className="settings-card" key={item.id}>
                  <h3>Revision {item.id}</h3>
                  <p className="settings-hint">
                    <time dateTime={item.createdDate}>{formatLocalDateTime(item.createdDate)}</time>
                  </p>
                  <SettingsDiff before={item.before} after={item.after} scope={scope} />
                  <button
                    type="button"
                    className="settings-button settings-button--ghost"
                    disabled={restoreDisabled}
                    onClick={() => setReviewId(item.id)}
                  >
                    Restore previous values
                  </button>
                </section>
              ))}
              {history.hasNextPage && !history.isFetchNextPageError && (
                <button
                  type="button"
                  className="settings-button settings-button--ghost"
                  disabled={history.isFetching}
                  onClick={() => void history.fetchNextPage()}
                >
                  Load more
                </button>
              )}
            </>
          )}
        </div>
      </Modal>
    </>
  );
}
