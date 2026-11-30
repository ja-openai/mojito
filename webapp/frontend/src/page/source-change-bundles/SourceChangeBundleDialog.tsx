import './source-change-bundle.css';

import { type KeyboardEvent, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';

import {
  saveSourceChangeBundle,
  type SourceChangeBundle,
  type SourceChangeDecision,
  type SourceChangeItem,
  type SourceChangeSaveResult,
  type SourceChangeTranslation,
} from '../../api/source-change-bundles';
import { ConfirmModal } from '../../components/ConfirmModal';
import { Modal } from '../../components/Modal';
import { TranslationTextEditor } from '../../components/TranslationTextEditor';
import { useProtectedTextTokenGuard } from '../../hooks/useProtectedTextTokenGuard';
import { buildInlineDiffParts } from '../../utils/inlineDiff';
import { formatStatus } from '../workbench/workbench-helpers';
import { validateSourceChangeResult } from './source-change-batch';
import { loadSourceChangeItem } from './source-change-search';
import { SourceChangeTranslationPreview } from './SourceChangeBatchSource';
import { useSourceChangeReview } from './useSourceChangeReview';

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
  const [draft, setDraft] = useState<SourceChangeBundle | null>(null);
  const [busy, setBusy] = useState<'load' | 'preview' | 'apply' | null>('load');
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<SourceChangeSaveResult | null>(null);
  const [dirty, setDirty] = useState(false);
  const [submitted, setSubmitted] = useState(false);
  const [showDiscard, setShowDiscard] = useState(false);
  const [loadAttempt, setLoadAttempt] = useState(0);
  const dialogRef = useRef<HTMLDivElement>(null);
  const mounted = useRef(true);
  const source = draft?.strings[0];
  const { openReviewProject } = useSourceChangeReview();
  const [openingReview, setOpeningReview] = useState(false);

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
    void loadSourceChangeItem(tmTextUnitId)
      .then((item) => {
        if (!active) return;
        if (item.tmTextUnitId !== tmTextUnitId)
          throw new Error('The server returned a different source. Close and try again.');
        setDraft({ importId: crypto.randomUUID(), dryRun: true, strings: [item] });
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
  }, [tmTextUnitId, loadAttempt]);

  useEffect(() => {
    if (!dirty || (submitted && result && !result.dryRun)) return;
    const handleUnload = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener('beforeunload', handleUnload);
    return () => window.removeEventListener('beforeunload', handleUnload);
  }, [dirty, submitted, result]);

  const edit = (next: SourceChangeBundle) => {
    if (busy || submitted) return;
    setDraft(next);
    setDirty(true);
    setResult(null);
    setError(null);
  };
  const editSource = (next: SourceChangeItem) => {
    if (draft) edit({ ...draft, strings: [next] });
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
      const request = { ...draft, dryRun };
      const next = await saveSourceChangeBundle(request);
      validateSourceChangeResult(request, next);
      if (mounted.current) setResult(next);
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
    result.strings.every((item) => item.status === 'PREVIEWED' && !item.error),
  );
  const locked = Boolean(busy || submitted);
  const canPreview = Boolean(
    source && source.newSource !== source.source && source.newSource.length > 0,
  );
  const applied = Boolean(
    result &&
    !result.dryRun &&
    result.strings.every((item) => item.status === 'APPLIED' || item.status === 'REPLAYED'),
  );
  const openReviewSetup = async () => {
    const replacementId = result?.strings[0].newTmTextUnitId;
    if (!applied || !source || !replacementId || openingReview) return;
    setError(null);
    setOpeningReview(true);
    try {
      await openReviewProject([
        { tmTextUnitId: replacementId, repositoryName: source.repositoryName },
      ]);
      if (mounted.current) onClose();
    } catch (cause) {
      if (mounted.current) setError(errorMessage(cause));
    } finally {
      if (mounted.current) setOpeningReview(false);
    }
  };
  const needsRetry = submitted && !applied;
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
          {busy === 'load' && <p role="status">Loading source and configured locales…</p>}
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
                setBusy('load');
                setLoadAttempt((value) => value + 1);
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
                <p className="source-change-bundle__hint">
                  Copy original translations and their statuses, or adapt them for the new source.
                  Adapted translations need review. Translations that fail integrity checks are
                  marked Rejected and excluded from output. If the replacement already has different
                  text for a locale, skip that locale or revise the proposal before applying.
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
                {applied && result?.strings[0].newTmTextUnitId && (
                  <button
                    className="modal__button"
                    disabled={openingReview}
                    onClick={() => void openReviewSetup()}
                  >
                    Open review setup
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
          {missing
            ? 'Missing translation'
            : formatStatus(translation.status, translation.includedInLocalizedFile)}
        </span>
        <select
          aria-label={`${translation.locale} action`}
          value={translation.decision}
          disabled={disabled}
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
  result: SourceChangeSaveResult;
  source: SourceChangeItem;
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
