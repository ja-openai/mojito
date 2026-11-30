import './source-change-bundle.css';

import { useQuery } from '@tanstack/react-query';
import { type KeyboardEvent, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';

import {
  exportSourceChangeBundle,
  saveSourceChangeBundle,
  type SourceChangeBundle,
  type SourceChangeDecision,
  type SourceChangeExistingTranslationPolicy,
  type SourceChangeImport,
  type SourceChangeResult,
  type SourceChangeReviewOptions,
  type SourceChangeTranslation,
} from '../../api/source-change-bundles';
import { fetchTeams } from '../../api/teams';
import { ConfirmModal } from '../../components/ConfirmModal';
import { Modal } from '../../components/Modal';
import { TranslationTextEditor } from '../../components/TranslationTextEditor';
import { useProtectedTextTokenGuard } from '../../hooks/useProtectedTextTokenGuard';
import { buildInlineDiffParts } from '../../utils/inlineDiff';
import { formatStatus } from '../workbench/workbench-helpers';
import { bindSourceChangeDestinations, validateSourceChangeResult } from './source-change-batch';
import { SourceChangeTranslationPreview } from './SourceChangeBatchSource';

const decisionLabels: Record<SourceChangeDecision, string> = {
  REUSE: 'Keep translation',
  REPLACE: 'Adapt translation',
  SKIP: 'Skip locale',
};

export function SourceChangeBundleDialog({
  tmTextUnitId,
  onClose,
}: {
  tmTextUnitId: number;
  onClose: () => void;
}) {
  const [draft, setDraft] = useState<SourceChangeImport | null>(null);
  const [busy, setBusy] = useState<'export' | 'preview' | 'apply' | null>('export');
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<SourceChangeResult | null>(null);
  const [dirty, setDirty] = useState(false);
  const [submitted, setSubmitted] = useState(false);
  const [showDiscard, setShowDiscard] = useState(false);
  const [exportAttempt, setExportAttempt] = useState(0);
  const dialogRef = useRef<HTMLDivElement>(null);
  const mounted = useRef(true);
  const source = draft?.strings[0];
  const review = draft?.reviewProject;
  const teams = useQuery({
    queryKey: ['teams', 'source-change-bundle'],
    queryFn: fetchTeams,
    enabled: Boolean(review),
    staleTime: 30_000,
  });

  useEffect(() => {
    mounted.current = true;
    const previousFocus = document.activeElement;
    dialogRef.current?.focus();
    return () => {
      mounted.current = false;
      if (previousFocus instanceof HTMLElement) previousFocus.focus();
    };
  }, []);

  useEffect(() => {
    let active = true;
    void exportSourceChangeBundle({ tmTextUnitIds: [tmTextUnitId] })
      .then((bundle) => {
        if (!active) return;
        if (bundle.strings.length !== 1 || bundle.strings[0].tmTextUnitId !== tmTextUnitId) {
          throw new Error('The server returned a different source. Close and try again.');
        }
        setDraft({
          ...bundle,
          strings: bundle.strings.map((item) => ({
            ...item,
            existingTranslationPolicy: item.existingTranslationPolicy ?? 'KEEP_EXISTING',
            destinationFingerprint: undefined,
          })),
        });
      })
      .catch((cause: unknown) => {
        if (active) setError(errorMessage(cause));
      })
      .finally(() => {
        if (active) setBusy(null);
      });
    return () => {
      active = false;
    };
  }, [tmTextUnitId, exportAttempt]);

  useEffect(() => {
    if (!dirty || (submitted && result && !result.dryRun)) return;
    const handleUnload = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener('beforeunload', handleUnload);
    return () => window.removeEventListener('beforeunload', handleUnload);
  }, [dirty, submitted, result]);

  const edit = (next: SourceChangeImport) => {
    if (busy || submitted) return;
    setDraft({
      ...next,
      strings: next.strings.map((item) => ({ ...item, destinationFingerprint: undefined })),
    });
    setDirty(true);
    setResult(null);
    setError(null);
  };
  const editSource = (next: SourceChangeBundle) => {
    if (draft) edit({ ...draft, strings: [next] });
  };
  const editReview = (next: SourceChangeReviewOptions | null) => {
    if (draft) edit({ ...draft, reviewProject: next });
  };
  const requestClose = () => {
    if (busy === 'apply') return;
    if (dirty && !submitted) setShowDiscard(true);
    else onClose();
  };
  const save = async (dryRun: boolean) => {
    if (!draft || busy) return;
    setBusy(dryRun ? 'preview' : 'apply');
    setError(null);
    if (!dryRun) setSubmitted(true);
    try {
      const request = {
        ...draft,
        dryRun,
        strings: dryRun
          ? draft.strings.map((item) => ({ ...item, destinationFingerprint: undefined }))
          : draft.strings,
      };
      const next = await saveSourceChangeBundle(request);
      validateSourceChangeResult(request, next);
      if (mounted.current) {
        if (dryRun)
          setDraft({
            ...request,
            strings: bindSourceChangeDestinations(request.strings, next.strings),
          });
        setResult(next);
      }
    } catch (cause) {
      if (mounted.current) {
        setError(errorMessage(cause));
        setResult(null);
      }
    } finally {
      if (mounted.current) setBusy(null);
    }
  };
  const readyToApply = Boolean(
    result?.dryRun &&
    result.importId === draft?.importId &&
    result.strings.length === 1 &&
    result.strings[0].itemId === source?.itemId &&
    result.strings.every((item) => item.status === 'PREVIEWED' && !item.error) &&
    draft?.strings.every((item) => Boolean(item.destinationFingerprint)) &&
    result.reviewProject.status !== 'FAILED' &&
    !result.reviewProject.error,
  );
  const locked = Boolean(busy || submitted);
  const invalidReviewLocales = Boolean(
    review?.locales &&
    (!review.locales.length ||
      review.locales.some(
        (locale) =>
          !source?.translations.some(
            (entry) => entry.locale === locale && entry.decision !== 'SKIP',
          ),
      )),
  );
  const canPreview = Boolean(
    source &&
    source.newSource !== source.source &&
    source.newSource.length > 0 &&
    (!review || review.name.trim()) &&
    !invalidReviewLocales,
  );
  const applied = Boolean(
    result &&
    !result.dryRun &&
    result.strings.every((item) => item.status === 'APPLIED' || item.status === 'REPLAYED'),
  );
  const needsRetry = submitted && (!applied || result?.reviewProject.status === 'FAILED');
  const handleKeys = (event: KeyboardEvent<HTMLDivElement>) => {
    if (showDiscard) return;
    if (event.key === 'Escape') {
      event.stopPropagation();
      event.preventDefault();
      requestClose();
    }
    if (event.key !== 'Tab') return;
    const controls = dialogRef.current?.querySelectorAll<HTMLElement>(
      'button:not(:disabled), input:not(:disabled), textarea:not(:disabled), select:not(:disabled), a[href], [tabindex="0"], [contenteditable="true"]',
    );
    if (!controls?.length) return;
    const first = controls[0];
    const last = controls[controls.length - 1];
    if (
      event.shiftKey &&
      (document.activeElement === first || document.activeElement === dialogRef.current)
    ) {
      event.preventDefault();
      last.focus();
    } else if (!event.shiftKey && document.activeElement === last) {
      event.preventDefault();
      first.focus();
    }
  };

  return (
    <>
      <Modal open size="xl" ariaLabel="Prepare source change" className="source-change-bundle">
        <div ref={dialogRef} tabIndex={-1} onKeyDown={handleKeys} aria-busy={Boolean(busy)}>
          <div className="modal__header">
            <h2 className="modal__title">Prepare source change</h2>
            <button className="modal__button" onClick={requestClose} disabled={busy === 'apply'}>
              Close
            </button>
          </div>
          <p className="modal__body">
            Prepare a replacement source with its translations. Your normal source push activates
            it; this does not edit source files or replace the current source.
          </p>
          {busy === 'export' && <p role="status">Loading source and configured locales…</p>}
          {error && (
            <p className="source-change-bundle__error" role="alert">
              {error}
            </p>
          )}
          {!source && !busy && (
            <button
              className="modal__button"
              onClick={() => {
                setError(null);
                setBusy('export');
                setExportAttempt((value) => value + 1);
              }}
            >
              Retry loading
            </button>
          )}
          {source && (
            <>
              <div className="source-change-bundle__identity">
                <strong>{source.name}</strong>
                <span>
                  {source.repositoryName} · {source.assetPath}
                </span>
              </div>
              <div className="source-change-bundle__sources">
                <div>
                  <h3>Current source</h3>
                  <div className="source-change-bundle__text">
                    <InlineDiff current={source.source} proposed={source.newSource} side="old" />
                  </div>
                </div>
                <label>
                  <span>Replacement source</span>
                  <textarea
                    aria-label="Replacement source"
                    value={source.newSource}
                    disabled={locked}
                    rows={3}
                    onChange={(event) => editSource({ ...source, newSource: event.target.value })}
                  />
                </label>
              </div>
              <section className="source-change-bundle__section" aria-label="Translations">
                <h3>Translations ({source.translations.length})</h3>
                <label>
                  When a translation already exists
                  <select
                    aria-label="When a translation already exists"
                    value={source.existingTranslationPolicy ?? 'KEEP_EXISTING'}
                    disabled={locked}
                    onChange={(event) =>
                      editSource({
                        ...source,
                        existingTranslationPolicy: event.target
                          .value as SourceChangeExistingTranslationPolicy,
                      })
                    }
                  >
                    <option value="KEEP_EXISTING">Keep existing</option>
                    <option value="OVERWRITE">Overwrite with prepared translation</option>
                  </select>
                </label>
                <p className="source-change-bundle__hint">
                  {source.existingTranslationPolicy === 'OVERWRITE'
                    ? 'Overwrite changes existing translations, including those already in use when the replacement source is active.'
                    : 'Keep translations already saved for the replacement source, including their status and update policy.'}
                </p>
                <p className="source-change-bundle__hint">
                  Copy original translations and their statuses, or adapt them for the new source.
                  Adapted translations need review. Translations that fail integrity checks are
                  marked Rejected and excluded from output. Preserved and read-only translations are
                  copied unchanged with their original status unless integrity checks fail.
                </p>
                {!source.translations.length && <p>No configured target locales.</p>}
                {source.translations.map((translation, index) => (
                  <TranslationRow
                    key={translation.localeId}
                    translation={translation}
                    newSource={source.newSource}
                    disabled={locked}
                    onChange={(next) =>
                      editSource({
                        ...source,
                        translations: source.translations.map((entry, i) =>
                          i === index ? next : entry,
                        ),
                      })
                    }
                  />
                ))}
              </section>
              <section
                className="source-change-bundle__section"
                aria-label="Review project options"
              >
                <label className="source-change-bundle__checkbox">
                  <input
                    type="checkbox"
                    checked={Boolean(review)}
                    disabled={locked}
                    onChange={(event) =>
                      editReview(
                        event.target.checked
                          ? {
                              name: `Source change: ${source.name}`,
                              assignTranslator: false,
                            }
                          : null,
                      )
                    }
                  />
                  Create a dedicated review project
                </label>
                {review && (
                  <div className="source-change-bundle__review">
                    <label>
                      Project name
                      <input
                        value={review.name}
                        disabled={locked}
                        onChange={(event) => editReview({ ...review, name: event.target.value })}
                      />
                    </label>
                    <label>
                      Review team
                      <select
                        value={review.teamId ?? ''}
                        disabled={locked || teams.isLoading}
                        onChange={(event) =>
                          editReview({
                            ...review,
                            teamId: event.target.value ? Number(event.target.value) : null,
                          })
                        }
                      >
                        <option value="">No team</option>
                        {teams.data
                          ?.filter((team) => team.enabled)
                          .map((team) => (
                            <option key={team.id} value={team.id}>
                              {team.name}
                            </option>
                          ))}
                      </select>
                    </label>
                    {teams.isError && (
                      <p role="alert">
                        Could not load review teams.{' '}
                        <button
                          className="modal__button"
                          disabled={locked}
                          onClick={() => void teams.refetch()}
                        >
                          Retry teams
                        </button>
                      </p>
                    )}
                    <label>
                      Due date
                      <input
                        type="date"
                        disabled={locked}
                        value={review.dueDate?.slice(0, 10) ?? ''}
                        onChange={(event) =>
                          editReview({
                            ...review,
                            dueDate: event.target.value ? `${event.target.value}T23:59:59Z` : null,
                          })
                        }
                      />
                    </label>
                    <p className="source-change-bundle__hint">
                      Leave the date empty for seven days from creation.
                    </p>
                    <label className="source-change-bundle__checkbox">
                      <input
                        type="checkbox"
                        checked={review.assignTranslator ?? false}
                        disabled={locked}
                        onChange={(event) =>
                          editReview({ ...review, assignTranslator: event.target.checked })
                        }
                      />
                      Assign reviewers using the team’s locale pools
                    </label>
                    <fieldset disabled={locked}>
                      <legend>Review locales</legend>
                      <label className="source-change-bundle__checkbox">
                        <input
                          type="checkbox"
                          checked={!review.locales}
                          onChange={(event) =>
                            editReview({
                              ...review,
                              locales: event.target.checked ? undefined : [],
                            })
                          }
                        />
                        All saved locales
                      </label>
                      {review.locales &&
                        source.translations
                          .filter((entry) => entry.decision !== 'SKIP')
                          .map((entry) => (
                            <label className="source-change-bundle__checkbox" key={entry.localeId}>
                              <input
                                type="checkbox"
                                checked={review.locales?.includes(entry.locale)}
                                onChange={(event) =>
                                  editReview({
                                    ...review,
                                    locales: event.target.checked
                                      ? [...(review.locales ?? []), entry.locale]
                                      : review.locales?.filter((locale) => locale !== entry.locale),
                                  })
                                }
                              />
                              {entry.locale}
                            </label>
                          ))}
                    </fieldset>
                    {invalidReviewLocales && (
                      <p className="source-change-bundle__hint">
                        Choose at least one locale that will be saved, or use all saved locales.
                      </p>
                    )}
                  </div>
                )}
              </section>
              {result && <ResultSummary result={result} source={source} onNavigate={onClose} />}
              {submitted && !applied && (
                <p className="source-change-bundle__hint">
                  This submission is fixed for safe retries. Retry the same import to check its
                  outcome. To change the proposal, close and prepare a new source change.
                </p>
              )}
              <div className="modal__actions">
                {!submitted && (
                  <button
                    className="modal__button"
                    disabled={locked || !canPreview}
                    onClick={() => void save(true)}
                  >
                    {busy === 'preview' ? 'Checking…' : 'Preview changes'}
                  </button>
                )}
                {!submitted && (
                  <button
                    className="modal__button modal__button--primary"
                    disabled={locked || !readyToApply}
                    onClick={() => void save(false)}
                  >
                    Apply source change
                  </button>
                )}
                {needsRetry && (
                  <button
                    className="modal__button modal__button--primary"
                    disabled={Boolean(busy)}
                    onClick={() => void save(false)}
                  >
                    {busy === 'apply' ? 'Applying…' : 'Retry same import'}
                  </button>
                )}
              </div>
              {!submitted && !readyToApply && (
                <p className="source-change-bundle__hint">
                  Preview the edited source and translations before applying.
                </p>
              )}
              {busy === 'apply' && <p role="status">Preparing the source and translations…</p>}
            </>
          )}
        </div>
      </Modal>
      <ConfirmModal
        open={showDiscard}
        title="Discard source change?"
        body="Your proposed source and translation edits have not been applied."
        confirmLabel="Discard draft"
        cancelLabel="Keep editing"
        onCancel={() => setShowDiscard(false)}
        onConfirm={onClose}
      />
    </>
  );
}

function TranslationRow({
  translation,
  newSource,
  disabled,
  onChange,
}: {
  translation: SourceChangeTranslation;
  newSource: string;
  disabled: boolean;
  onChange: (value: SourceChangeTranslation) => void;
}) {
  const target = translation.newTarget ?? '';
  const guard = useProtectedTextTokenGuard(target, 'icu-html');
  const protectedLocale = translation.updatePolicy !== 'NORMAL';
  const missing = translation.target === null;
  return (
    <div
      className="source-change-bundle__translation"
      role="group"
      aria-label={`${translation.locale} translation`}
    >
      <div className="source-change-bundle__translation-heading">
        <strong>{translation.locale}</strong>
        <span className="source-change-bundle__hint">
          {protectedLocale
            ? `${translation.updatePolicy === 'PRESERVE' ? 'Preserve' : 'Read-only'}${translation.decision === 'REUSE' ? ' · copied unchanged' : ''}`
            : missing
              ? 'Missing translation'
              : formatStatus(translation.status, translation.includedInLocalizedFile)}
        </span>
        <select
          aria-label={`${translation.locale} action`}
          value={translation.decision}
          disabled={disabled || protectedLocale}
          onChange={(event) => {
            const decision = event.target.value as SourceChangeDecision;
            onChange({
              ...translation,
              decision,
              newTarget:
                decision === 'REPLACE' ? (translation.newTarget ?? '') : translation.target,
            });
          }}
        >
          <option value="REUSE" disabled={missing}>
            {decisionLabels.REUSE}
          </option>
          <option value="REPLACE">{decisionLabels.REPLACE}</option>
          <option value="SKIP">{decisionLabels.SKIP}</option>
        </select>
      </div>
      <div className="source-change-bundle__targets">
        <div>
          <span className="source-change-bundle__hint">Current translation</span>
          <div className="source-change-bundle__text">
            {missing ? (
              'No translation'
            ) : (
              <InlineDiff current={translation.target ?? ''} proposed={target} side="old" />
            )}
          </div>
        </div>
        <div>
          <span className="source-change-bundle__hint">
            {translation.decision === 'SKIP' ? 'Skipped' : 'Proposed translation'}
          </span>
          {translation.decision === 'REPLACE' ? (
            <TranslationTextEditor
              assisted
              value={target}
              source={newSource}
              ariaLabel={`${translation.locale} proposed translation`}
              readOnly={disabled}
              lang={translation.locale}
              dir="auto"
              minRows={2}
              maxRows={6}
              protectedTokens={guard.protectedTokens}
              protectedDiagnostics={guard.diagnostics}
              validateNextValue={guard.validateNextValue}
              onChange={(newTarget) => onChange({ ...translation, newTarget, decision: 'REPLACE' })}
            />
          ) : (
            <div className="source-change-bundle__text">
              {translation.decision === 'SKIP' ? (
                'No translation will be written.'
              ) : (
                <InlineDiff current={translation.target ?? ''} proposed={target} side="new" />
              )}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}

function InlineDiff({
  current,
  proposed,
  side,
}: {
  current: string;
  proposed: string;
  side: 'old' | 'new';
}) {
  return (
    <>
      {buildInlineDiffParts(current, proposed, side).map((part, index) =>
        part.kind === 'removed' ? (
          <del key={index}>{part.value}</del>
        ) : part.kind === 'added' ? (
          <ins key={index}>{part.value}</ins>
        ) : (
          <span key={index}>{part.value}</span>
        ),
      )}
    </>
  );
}

function ResultSummary({
  result,
  source,
  onNavigate,
}: {
  result: SourceChangeResult;
  source: SourceChangeBundle;
  onNavigate: () => void;
}) {
  return (
    <section
      className="source-change-bundle__section source-change-bundle__result"
      aria-label={result.dryRun ? 'Source change preview' : 'Source change result'}
      aria-live="polite"
    >
      <h3>{result.dryRun ? 'Preview' : 'Result'}</h3>
      {result.strings.map((item) => (
        <div key={item.itemId}>
          <p>
            <strong>
              {item.status === 'PREVIEWED'
                ? 'Ready to apply'
                : item.status === 'APPLIED'
                  ? 'Source change prepared'
                  : item.status === 'REPLAYED'
                    ? 'Already applied — original result returned'
                    : item.status === 'CONFLICT'
                      ? 'Source or translation conflict'
                      : 'Cannot apply source change'}
            </strong>
          </p>
          {item.error && (
            <p className="source-change-bundle__error" role="alert">
              {item.error}
            </p>
          )}
          {item.newTmTextUnitId && !result.dryRun && (
            <p>
              <Link to={`/text-units/${item.newTmTextUnitId}`} onClick={onNavigate}>
                Open prepared source #{item.newTmTextUnitId}
              </Link>
            </p>
          )}
          {result.dryRun &&
            item.destinationActive &&
            item.translations.some((entry) => entry.outcome === 'REPLACED') && (
              <p className="source-change-bundle__hint">
                This replacement source is already active. Applying will overwrite its existing
                translations.
              </p>
            )}
          {item.translations.length > 0 && (
            <ul className="source-change-bundle__result-translations">
              {item.translations.map((translation) => {
                const entry = source.translations.find(
                  (candidate) => candidate.localeId === translation.localeId,
                );
                return entry ? (
                  <li key={translation.localeId}>
                    <SourceChangeTranslationPreview entry={entry} result={item} />
                  </li>
                ) : (
                  <li key={translation.localeId}>
                    {translation.locale}: {decisionLabels[translation.action]}
                    {translation.action !== 'SKIP'
                      ? ` · ${formatStatus(translation.status, translation.includedInLocalizedFile)} · ${translation.includedInLocalizedFile ? 'included in output' : 'excluded from output'}`
                      : ''}
                    {translation.integrityError && (
                      <p className="source-change-bundle__error" role="alert">
                        Integrity check failed: {translation.integrityError}
                      </p>
                    )}
                  </li>
                );
              })}
            </ul>
          )}
        </div>
      ))}
      {result.reviewProject.status === 'PREVIEWED' && (
        <p>A dedicated review project will be created after applying.</p>
      )}
      {result.reviewProject.status === 'SKIPPED' && (
        <p>No review project was created for the selected locales.</p>
      )}
      {result.reviewProject.error && (
        <p className="source-change-bundle__error" role="alert">
          Review project: {result.reviewProject.error}
        </p>
      )}
      {result.reviewProject.projectIds.map((id) => (
        <p key={id}>
          <Link to={`/review-projects/${id}`} onClick={onNavigate}>
            Open review project #{id}
          </Link>
        </p>
      ))}
      {!result.dryRun &&
        result.strings.some((item) => item.status === 'APPLIED' || item.status === 'REPLAYED') && (
          <p>Your normal source push is still required to activate the prepared source.</p>
        )}
    </section>
  );
}

function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : 'The source change request failed.';
}
