import { Link } from 'react-router-dom';

import type { SourceChangeItem, SourceChangeItemResult } from '../../api/source-change-bundles';
import { buildInlineDiffParts } from '../../utils/inlineDiff';
import { formatStatus } from '../workbench/workbench-helpers';
import {
  type SourceChangeAiRecommendation,
  sourceChangeRecommendationKey,
} from './source-change-batch';
import { buildSourceChangeDiffParts } from './source-change-literal-diff';

export function SourceChangeBatchSource({
  source,
  find,
  replacement,
  result,
  selected,
  busy,
  onClose,
  aiRecommendations,
}: {
  source: SourceChangeItem;
  find: string;
  replacement: string;
  result: SourceChangeItemResult | undefined;
  selected: boolean;
  busy: boolean;
  onClose: () => void;
  aiRecommendations?: Record<string, SourceChangeAiRecommendation>;
}) {
  const applied = result?.status === 'APPLIED' || result?.status === 'REPLAYED';
  const blocked =
    result?.status === 'INVALID' || result?.status === 'CONFLICT' || Boolean(result?.error);
  const status = !selected
    ? 'Excluded'
    : applied
      ? result?.status === 'REPLAYED'
        ? 'Replayed'
        : 'Applied'
      : blocked
        ? 'Blocked'
        : 'Ready';
  const changed = source.translations.filter((entry) => {
    const saved = result?.translations.find(
      (translation) => translation.localeId === entry.localeId,
    );
    return (
      entry.decision !== 'SKIP' &&
      (entry.decision === 'REPLACE' ||
        saved?.integrityError ||
        saved?.includedInLocalizedFile === false ||
        (saved &&
          (saved.status !== entry.status ||
            saved.includedInLocalizedFile !== entry.includedInLocalizedFile)))
    );
  });
  const unchanged = source.translations.filter((entry) => !changed.includes(entry));
  const reused = unchanged.filter((entry) => entry.decision === 'REUSE').length;
  const skipped = source.translations.filter((entry) => entry.decision === 'SKIP').length;
  const outcomes = unchanged.map(
    (entry) =>
      result?.translations.find((translation) => translation.localeId === entry.localeId)?.outcome,
  );
  const hasOutcomes = outcomes.length > 0 && outcomes.every(Boolean);
  return (
    <article className="source-change-batch__item" aria-label={`Source #${source.tmTextUnitId}`}>
      <header className="source-change-batch__item-header">
        <div className="source-change-batch__identity">
          <div className="source-change-batch__identity-line">
            <strong>Source #{source.tmTextUnitId}</strong>
            <span title={`${source.repositoryName} · ${source.assetPath}`}>
              {source.repositoryName} · {source.assetPath}
            </span>
          </div>
          <span className="source-change-batch__key" title={source.name}>
            Key: {source.name}
          </span>
        </div>
        <span
          className={`source-change-batch__badge source-change-batch__badge--${blocked ? 'blocked' : applied ? 'applied' : 'ready'}`}
        >
          {status}
        </span>
      </header>
      {result?.error && (
        <p className="source-change-bundle__error source-change-batch__blocked-reason">
          {result.error}
        </p>
      )}
      <div className="source-change-bundle__sources source-change-batch__diff">
        <section aria-label="Current source">
          <h3>Current source</h3>
          <Diff
            current={source.source}
            proposed={source.newSource}
            side="old"
            literalReplacement={{ find, replacement }}
          />
        </section>
        <section aria-label="Proposed source">
          <h3>Proposed source</h3>
          <Diff
            current={source.source}
            proposed={source.newSource}
            side="new"
            literalReplacement={{ find, replacement }}
          />
        </section>
      </div>
      {changed.length > 0 && (
        <section className="source-change-batch__adapted" aria-label="Translation changes">
          <h3>Translation changes ({changed.length})</h3>
          {changed.map((entry) => (
            <SourceChangeTranslationPreview
              key={entry.localeId}
              entry={entry}
              result={result}
              aiRecommendation={
                aiRecommendations?.[sourceChangeRecommendationKey(source.itemId, entry.localeId)]
              }
            />
          ))}
        </section>
      )}
      {unchanged.length > 0 && (
        <details className="source-change-batch__translations">
          <summary>
            {unchanged.length} {changed.length ? 'other translations' : 'translations'} ·{' '}
            {hasOutcomes
              ? `${outcomes.filter((outcome) => outcome === 'KEPT').length} kept · ${outcomes.filter((outcome) => outcome === 'ADDED').length} added · ${outcomes.filter((outcome) => outcome === 'SKIPPED').length} skipped`
              : `${reused} keep · ${skipped} skip`}
          </summary>
          {unchanged.map((entry) => (
            <SourceChangeTranslationPreview
              key={entry.localeId}
              entry={entry}
              result={result}
              aiRecommendation={
                aiRecommendations?.[sourceChangeRecommendationKey(source.itemId, entry.localeId)]
              }
            />
          ))}
        </details>
      )}
      {!source.translations.length && (
        <p className="source-change-bundle__hint">No configured target locales.</p>
      )}
      {applied && result?.newTmTextUnitId && !busy && (
        <Link
          className="source-change-batch__prepared-link"
          to={`/text-units/${result.newTmTextUnitId}`}
          onClick={onClose}
        >
          Open prepared source #{result.newTmTextUnitId}
        </Link>
      )}
    </article>
  );
}

export function SourceChangeTranslationPreview({
  entry,
  result,
  aiRecommendation,
}: {
  entry: SourceChangeItem['translations'][number];
  result: SourceChangeItemResult | undefined;
  aiRecommendation?: SourceChangeAiRecommendation;
}) {
  const saved = result?.translations.find((translation) => translation.localeId === entry.localeId);
  const outcome = saved?.outcome;
  const kept = outcome === 'KEPT';
  const skipped = outcome === 'SKIPPED' || (!outcome && entry.decision === 'SKIP');
  const currentTarget = entry.target;
  const preparedTarget = outcome ? saved?.target : entry.newTarget;
  const currentStatus =
    entry.target === null ? 'Missing' : formatStatus(entry.status, entry.includedInLocalizedFile);
  const nextStatus =
    saved && !skipped ? formatStatus(saved.status, saved.includedInLocalizedFile) : currentStatus;
  return (
    <section
      className="source-change-bundle__translation"
      aria-label={`${entry.locale} translation`}
    >
      <div className="source-change-bundle__translation-heading">
        <strong>{entry.locale}</strong>
        <span className="source-change-batch__decision">
          {outcome
            ? { KEPT: 'Kept', ADDED: 'Added', SKIPPED: 'Skipped' }[outcome]
            : entry.decision === 'REUSE'
              ? 'Keep translation text'
              : entry.decision === 'REPLACE'
                ? 'Adapt translation'
                : 'Skip locale'}
        </span>
        {!skipped && (
          <span className="source-change-bundle__hint">
            Status:{' '}
            {kept || currentStatus === nextStatus ? nextStatus : `${currentStatus} → ${nextStatus}`}
          </span>
        )}
      </div>
      {aiRecommendation && !kept && !skipped && (
        <p className="source-change-bundle__hint">
          AI recommendation: {aiRecommendation.status === 'ACCEPTED' ? 'Accepted' : 'Needs review'}.
          {aiRecommendation.explanation && ` ${aiRecommendation.explanation}`}
        </p>
      )}
      {!skipped && saved && (
        <p className="source-change-bundle__hint">
          {saved.includedInLocalizedFile ? 'Included in output' : 'Excluded from output'}
        </p>
      )}
      {saved?.integrityError && (
        <p className="source-change-bundle__error" role="alert">
          Integrity check failed: {saved.integrityError}
        </p>
      )}
      {skipped ? (
        <p className="source-change-bundle__hint">No translation changes for this locale.</p>
      ) : kept || currentTarget === preparedTarget ? (
        <p className="source-change-bundle__text">{preparedTarget}</p>
      ) : (
        <div className="source-change-bundle__targets source-change-batch__diff">
          <section aria-label="Current translation">
            <h3>Current translation</h3>
            <Diff current={currentTarget ?? ''} proposed={preparedTarget ?? ''} side="old" />
          </section>
          <section aria-label="Proposed translation">
            <h3>Proposed translation</h3>
            <Diff current={currentTarget ?? ''} proposed={preparedTarget ?? ''} side="new" />
          </section>
        </div>
      )}
    </section>
  );
}

function Diff({
  current,
  proposed,
  side,
  literalReplacement,
}: {
  current: string;
  proposed: string;
  side: 'old' | 'new';
  literalReplacement?: { find: string; replacement: string };
}) {
  const parts = literalReplacement
    ? buildSourceChangeDiffParts(
        current,
        proposed,
        side,
        literalReplacement.find,
        literalReplacement.replacement,
      )
    : buildInlineDiffParts(current, proposed, side);
  return (
    <div className="source-change-bundle__text">
      {parts.map((part, index) =>
        part.kind === 'removed' ? (
          <del key={index}>{part.value}</del>
        ) : part.kind === 'added' ? (
          <ins key={index}>{part.value}</ins>
        ) : (
          <span key={index}>{part.value}</span>
        ),
      )}
    </div>
  );
}
