import { useInfiniteQuery } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';

import {
  configurationHistoryQueryKey,
  fetchConfigurationHistory,
  type HistoryScope,
  type SettingsSnapshot,
} from '../../api/configuration-history';
import { Modal } from '../../components/Modal';
import { formatLocalDateTime } from '../../utils/dateTime';
import { TRANSLATION_CONTEXT_OPTIONS } from './translation-context-options';

const fieldLabels = {
  targetLocaleTags: 'Translation locale override',
  contextMode: 'Translation context',
  integrityConfigurationId: 'Integrity checker configuration',
  name: 'Configuration name',
  rules: 'Checker rules',
  generationExcludedLocaleTags: 'Generation exclusion override',
};
function describeSetting(
  field: keyof SettingsSnapshot,
  values: SettingsSnapshot,
  configurationNames?: ReadonlyMap<number, string>,
) {
  if (values[field] === undefined) return 'Not recorded';
  switch (field) {
    case 'name':
      return values.name;
    case 'rules':
      return (
        values.rules
          ?.map(
            (rule) => `${rule.assetExtension || '(no extension)'} — ${rule.integrityCheckerType}`,
          )
          .join(', ') || 'No configured checkers'
      );
    case 'integrityConfigurationId': {
      const id = values.integrityConfigurationId;
      return id == null
        ? 'Repository-specific rules'
        : (configurationNames?.get(id) ?? `Configuration #${id}`);
    }
    case 'targetLocaleTags':
      return values.targetLocaleTags === null
        ? 'Use global locales'
        : values.targetLocaleTags?.join(', ') || 'None';
    case 'generationExcludedLocaleTags':
      return values.generationExcludedLocaleTags === null
        ? 'Use global exclusions'
        : values.generationExcludedLocaleTags?.join(', ') || 'None';
    case 'contextMode':
      return (
        TRANSLATION_CONTEXT_OPTIONS.find((option) => option.value === values.contextMode)?.label ??
        'No repository override'
      );
  }
}

function SettingsDiff({
  before,
  after,
  scope,
  configurationNames,
  preview = false,
}: {
  preview?: boolean;
  before: SettingsSnapshot;
  after: SettingsSnapshot;
  scope: HistoryScope;
  configurationNames?: ReadonlyMap<number, string>;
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
              <td>{describeSetting(field, before, configurationNames)}</td>
              <td>{describeSetting(field, after, configurationNames)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function ConfigurationHistory({
  scope,
  configurationNames,
  currentValues,
  onRestore,
  restoreDisabled,
  getRestoreProblem,
}: {
  scope: HistoryScope;
  configurationNames?: ReadonlyMap<number, string>;
  currentValues: SettingsSnapshot;
  onRestore: (values: SettingsSnapshot) => void;
  restoreDisabled: boolean;
  getRestoreProblem?: (values: SettingsSnapshot) => string | undefined;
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
  const restoreProblem = values && getRestoreProblem?.(values);
  function canRestore(previous: SettingsSnapshot) {
    return (
      !restoreDisabled &&
      (Object.keys(previous) as (keyof SettingsSnapshot)[]).every(
        (field) => currentValues[field] !== undefined,
      )
    );
  }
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
              const controls =
                event.currentTarget.querySelectorAll<HTMLElement>('button:enabled, a[href]');
              const first = controls[0];
              const last = controls[controls.length - 1];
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
              <SettingsDiff
                before={currentValues}
                after={values}
                scope={scope}
                configurationNames={configurationNames}
                preview
              />
              {restoreProblem && <p className="settings-hint">{restoreProblem}</p>}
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
                  disabled={!canRestore(values) || !!restoreProblem}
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
                <p className="settings-hint">
                  {scope === 'translation' ? (
                    <>
                      No changes to the global translation locale list yet. Applying the list to a
                      repository is recorded in that repository’s history. Select the repository in{' '}
                      <Link to="/settings/system/repositories" onClick={close}>
                        Repository settings
                      </Link>
                      .
                    </>
                  ) : (
                    'No configuration changes recorded yet.'
                  )}
                </p>
              )}
              {items.map((item) => (
                <section className="settings-card" key={item.id}>
                  <h3>Revision {item.id}</h3>
                  <p className="settings-hint">
                    <time dateTime={item.createdDate}>{formatLocalDateTime(item.createdDate)}</time>
                  </p>
                  <SettingsDiff
                    before={item.before}
                    after={item.after}
                    scope={scope}
                    configurationNames={configurationNames}
                  />
                  {Object.keys(item.before).length > 0 && (
                    <button
                      type="button"
                      className="settings-button settings-button--ghost"
                      disabled={!canRestore(item.before)}
                      onClick={() => setReviewId(item.id)}
                    >
                      Restore previous values
                    </button>
                  )}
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
