import './settings-page.css';
import './admin-ai-translate-evaluations-page.css';

import { useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { Link, Navigate } from 'react-router-dom';

import {
  type ApiAiTranslateEvaluationExample,
  fetchAiTranslateEvaluations,
} from '../../api/ai-translate-evaluations';
import { SearchControl } from '../../components/SearchControl';
import { useUser } from '../../hooks/useUser';
import { LearningPagination } from './LearningPagination';
import { ReviewFeedbackPatternsPanel } from './ReviewFeedbackPatternsPanel';

type OutcomeFilter = 'all' | 'edited' | 'exact';

export function AdminAiTranslateEvaluationsPage() {
  const user = useUser();
  const [view, setView] = useState<'patterns' | 'translations'>('patterns');

  if (user.role !== 'ROLE_ADMIN') {
    return <Navigate to="/repositories" replace />;
  }

  return (
    <div className="settings-page settings-page--wide ai-evaluations-page">
      <header className="ai-evaluations-page__intro">
        <div>
          <h2>Learn from review edits</h2>
          <p className="settings-hint">
            Find recurring corrections and compare AI translations with human edits. Prompts only
            change when you edit them.
          </p>
        </div>
        <Link
          className="settings-button settings-button--secondary"
          to="/settings/system/ai-translate/prompts?tab=locales"
        >
          Edit prompts
        </Link>
      </header>
      <div className="ai-evaluations-page__views" role="group" aria-label="Learning views">
        <button
          type="button"
          aria-pressed={view === 'patterns'}
          aria-controls="learning-patterns"
          onClick={() => setView('patterns')}
        >
          Repeated edits
        </button>
        <button
          type="button"
          aria-pressed={view === 'translations'}
          aria-controls="learning-translations"
          onClick={() => setView('translations')}
        >
          Reviewed translations
        </button>
      </div>
      <div id="learning-patterns" hidden={view !== 'patterns'}>
        <ReviewFeedbackPatternsPanel />
      </div>
      <div id="learning-translations" hidden={view !== 'translations'}>
        <ReviewedTranslationsPanel active={view === 'translations'} />
      </div>
    </div>
  );
}

function ReviewedTranslationsPanel({ active }: { active: boolean }) {
  const [searchQuery, setSearchQuery] = useState('');
  const [outcomeFilter, setOutcomeFilter] = useState<OutcomeFilter>('edited');
  const [locale, setLocale] = useState('');
  const [repository, setRepository] = useState('');
  const [page, setPage] = useState(0);
  const [pageSize, setPageSize] = useState(10);
  const [cohortPage, setCohortPage] = useState(0);
  const [cohortPageSize, setCohortPageSize] = useState(10);
  const reportQuery = useQuery({
    queryKey: ['ai-translate-evaluations'],
    queryFn: () => fetchAiTranslateEvaluations(),
    staleTime: 30_000,
    enabled: active,
  });

  const examples = useMemo(() => {
    const search = searchQuery.trim().toLowerCase();
    return (reportQuery.data?.examples ?? []).filter(
      (example) =>
        (outcomeFilter === 'all' || example.exactAccepted === (outcomeFilter === 'exact')) &&
        (!locale || example.localeTag === locale) &&
        (!repository || String(example.repositoryId) === repository) &&
        (!search || evaluationSearchText(example).includes(search)),
    );
  }, [outcomeFilter, locale, repository, reportQuery.data?.examples, searchQuery]);
  const locales = [
    ...new Set([
      ...(reportQuery.data?.examples.map((example) => example.localeTag) ?? []),
      ...(locale ? [locale] : []),
    ]),
  ].sort();
  const repositories = [
    ...new Map(
      reportQuery.data?.examples.map((example) => [example.repositoryId, example.repositoryName]),
    ).entries(),
  ].sort((a, b) => a[1].localeCompare(b[1]));
  const currentPage = Math.min(page, Math.max(0, Math.ceil(examples.length / pageSize) - 1));
  const visibleExamples = examples.slice(currentPage * pageSize, (currentPage + 1) * pageSize);
  const cohorts = reportQuery.data?.cohorts ?? [];
  const currentCohortPage = Math.min(
    cohortPage,
    Math.max(0, Math.ceil(cohorts.length / cohortPageSize) - 1),
  );
  useEffect(() => {
    setPage(currentPage);
  }, [currentPage]);
  useEffect(() => {
    setCohortPage(currentCohortPage);
  }, [currentCohortPage]);
  const summary = reportQuery.data?.summary;
  const hasFilters = Boolean(searchQuery || locale || repository || outcomeFilter !== 'all');
  const clearFilters = () => {
    setSearchQuery('');
    setLocale('');
    setRepository('');
    setOutcomeFilter('all');
    setPage(0);
  };

  return (
    <section className="settings-card" aria-label="Reviewed translations">
      <div className="settings-card__header ai-evaluations-page__section-header">
        <div>
          <h2>Reviewed translations</h2>
          <p className="settings-hint">
            Search and filters apply to the latest {reportQuery.data?.examples.length ?? 0} loaded
            translations (up to 500), not the full review history.
          </p>
        </div>
      </div>
      {reportQuery.isError ? (
        <div className="ai-evaluations-page__error" role="alert">
          <span>
            {reportQuery.data
              ? 'Could not refresh evaluation evidence. Showing the last loaded results.'
              : 'Could not load evaluation evidence.'}
          </span>
          <button
            type="button"
            className="settings-button settings-button--secondary"
            disabled={reportQuery.isFetching}
            onClick={() => void reportQuery.refetch()}
          >
            {reportQuery.isFetching ? 'Retrying…' : 'Retry'}
          </button>
        </div>
      ) : null}
      {!reportQuery.data && !reportQuery.isError ? (
        <p className="ai-evaluations-page__empty" role="status">
          Loading review evidence…
        </p>
      ) : null}
      {summary ? (
        <>
          <details className="ai-evaluations-page__overview">
            <summary>
              Window summary and prompt cohorts{' '}
              <span className="settings-hint">
                All {summary.reviewedCount} reviewed translations
              </span>
            </summary>
            <p className="settings-hint">
              These totals and cohorts cover the entire loaded window and do not change with the
              filters below. Review edits are evidence to investigate, not proof that a prompt
              should change.
            </p>
            <div className="ai-evaluations-page__summary" aria-label="Full window summary">
              <SummaryCard label="Reviewed" value={String(summary.reviewedCount)} />
              <SummaryCard
                label="Accepted unchanged"
                value={formatPercent(summary.exactAcceptanceRate)}
                detail={`${summary.exactAcceptedCount} examples`}
              />
              <SummaryCard label="Edited" value={String(summary.editedCount)} />
              <SummaryCard
                label="Average edit distance"
                value={formatPercent(summary.averageNormalizedEditDistance)}
              />
            </div>
            <h3>Prompt cohorts</h3>
            <p className="settings-hint">
              Grouped by prompt, model, reasoning, verbosity, and locale. Older attempts may have an
              unknown prompt.
            </p>
            {cohorts.length === 0 ? (
              <p className="ai-evaluations-page__empty">No prompt cohorts yet.</p>
            ) : (
              <>
                <div className="ai-evaluations-page__cohorts">
                  <table>
                    <thead>
                      <tr>
                        <th>Prompt</th>
                        <th>Model and settings</th>
                        <th>Locale</th>
                        <th>Reviewed</th>
                        <th>Accepted unchanged</th>
                      </tr>
                    </thead>
                    <tbody>
                      {cohorts
                        .slice(
                          currentCohortPage * cohortPageSize,
                          (currentCohortPage + 1) * cohortPageSize,
                        )
                        .map((cohort) => (
                          <tr
                            key={JSON.stringify([
                              cohort.promptFingerprint,
                              cohort.model,
                              cohort.reasoningEffort,
                              cohort.textVerbosity,
                              cohort.localeTag,
                            ])}
                          >
                            <td>
                              <code title={cohort.promptFingerprint ?? 'Unknown historical prompt'}>
                                {shortFingerprint(cohort.promptFingerprint)}
                              </code>
                            </td>
                            <td>
                              {cohort.model ?? 'Unknown model'} ·{' '}
                              {cohort.reasoningEffort ?? 'default'} ·{' '}
                              {cohort.textVerbosity ?? 'default'}
                            </td>
                            <td>{cohort.localeTag}</td>
                            <td>{cohort.summary.reviewedCount}</td>
                            <td>{formatPercent(cohort.summary.exactAcceptanceRate)}</td>
                          </tr>
                        ))}
                    </tbody>
                  </table>
                </div>
                <LearningPagination
                  label="Prompt cohorts"
                  page={currentCohortPage}
                  pageSize={cohortPageSize}
                  total={cohorts.length}
                  onPageChange={setCohortPage}
                  onPageSizeChange={(size) => {
                    setCohortPageSize(size);
                    setCohortPage(0);
                  }}
                />
              </>
            )}
          </details>
          <div className="ai-evaluations-page__toolbar">
            <SearchControl
              value={searchQuery}
              onChange={(value) => {
                setSearchQuery(value);
                setPage(0);
              }}
              inputAriaLabel="Search reviewed translations"
              placeholder="Search source, translation, notes, or prompt…"
            />
            <div className="ai-evaluations-page__filters">
              <label className="settings-field">
                <span className="settings-field__label">Locale</span>
                <select
                  className="settings-input"
                  value={locale}
                  onChange={(event) => {
                    setLocale(event.target.value);
                    setPage(0);
                  }}
                >
                  <option value="">All locales</option>
                  {locales.map((tag) => (
                    <option key={tag} value={tag}>
                      {tag}
                    </option>
                  ))}
                </select>
              </label>
              <label className="settings-field">
                <span className="settings-field__label">Repository</span>
                <select
                  className="settings-input"
                  value={repository}
                  onChange={(event) => {
                    setRepository(event.target.value);
                    setPage(0);
                  }}
                >
                  <option value="">All repositories</option>
                  {repository && !repositories.some(([id]) => String(id) === repository) ? (
                    <option value={repository}>Repository {repository}</option>
                  ) : null}
                  {repositories.map(([id, name]) => (
                    <option key={id} value={id}>
                      {name}
                    </option>
                  ))}
                </select>
              </label>
              <label className="settings-field">
                <span className="settings-field__label">Outcome</span>
                <select
                  className="settings-input"
                  value={outcomeFilter}
                  onChange={(event) => {
                    setOutcomeFilter(event.target.value as OutcomeFilter);
                    setPage(0);
                  }}
                >
                  <option value="all">All outcomes</option>
                  <option value="edited">Edited</option>
                  <option value="exact">Accepted unchanged</option>
                </select>
              </label>
            </div>
          </div>
          <div className="ai-evaluations-page__results-header">
            <span className="settings-hint" role="status">
              {examples.length} of {reportQuery.data?.examples.length} translations match
            </span>
            {hasFilters ? (
              <button
                type="button"
                className="settings-button settings-button--secondary"
                onClick={clearFilters}
              >
                Clear filters
              </button>
            ) : null}
          </div>
          {examples.length === 0 ? (
            <p className="ai-evaluations-page__empty">
              {reportQuery.data?.examples.length
                ? 'No translations match these filters.'
                : 'No reviewed AI translations yet.'}
            </p>
          ) : (
            <div className="ai-evaluations-page__examples">
              {visibleExamples.map((example) => (
                <EvaluationExample
                  key={`${example.attemptId}-${example.reviewProjectId}`}
                  example={example}
                />
              ))}
            </div>
          )}
          <LearningPagination
            label="Reviewed translations"
            page={currentPage}
            pageSize={pageSize}
            total={examples.length}
            onPageChange={setPage}
            onPageSizeChange={(size) => {
              setPageSize(size);
              setPage(0);
            }}
          />
        </>
      ) : null}
    </section>
  );
}

function SummaryCard({ label, value, detail }: { label: string; value: string; detail?: string }) {
  return (
    <div className="settings-card ai-evaluations-page__summary-card">
      <span className="ai-evaluations-page__summary-label">{label}</span>
      <strong>{value}</strong>
      {detail ? <span className="settings-hint">{detail}</span> : null}
    </div>
  );
}

function EvaluationExample({ example }: { example: ApiAiTranslateEvaluationExample }) {
  return (
    <details className="ai-evaluations-page__example">
      <summary>
        <span
          className={`ai-evaluations-page__outcome${example.exactAccepted ? ' is-exact' : ' is-edited'}`}
        >
          {example.exactAccepted ? 'Accepted unchanged' : 'Edited'}
        </span>
        <span>{example.localeTag}</span>
        <span>{example.repositoryName}</span>
        <span className="ai-evaluations-page__source-preview" dir="auto">
          {example.source || '(empty source)'}
        </span>
        <span>{formatDateTime(example.reviewedAt)}</span>
      </summary>
      <div className="ai-evaluations-page__example-body">
        <div className="ai-evaluations-page__example-meta">
          <span>{example.model ?? 'Unknown model'}</span>
          <span>Prompt {shortFingerprint(example.promptFingerprint)}</span>
          <span>
            Edit distance{' '}
            {example.normalizedEditDistance == null
              ? 'not calculated'
              : formatPercent(example.normalizedEditDistance)}
          </span>
          <Link to={`/text-units/${example.tmTextUnitId}`}>Open text unit</Link>
          <Link to={`/review-projects/${example.reviewProjectId}`}>Open review project</Link>
        </div>
        <EvidenceField label="Source" value={example.source} />
        {example.sourceDescription ? (
          <EvidenceField label="Source description" value={example.sourceDescription} />
        ) : null}
        <div className="ai-evaluations-page__target-grid">
          <EvidenceField label="AI translation" value={example.aiTarget} />
          <EvidenceField label="Accepted translation" value={example.acceptedTarget} />
        </div>
        {example.decisionNotes ? (
          <EvidenceField label="Reviewer notes" value={example.decisionNotes} />
        ) : null}
      </div>
    </details>
  );
}

function EvidenceField({ label, value }: { label: string; value: string | null }) {
  return (
    <div className="ai-evaluations-page__field">
      <span>{label}</span>
      <div dir="auto">{value ?? '(empty)'}</div>
    </div>
  );
}

function evaluationSearchText(example: ApiAiTranslateEvaluationExample) {
  return [
    example.textUnitName,
    example.source,
    example.sourceDescription,
    example.aiTarget,
    example.acceptedTarget,
    example.decisionNotes,
    example.localeTag,
    example.repositoryName,
    example.model,
    example.promptFingerprint,
  ]
    .filter(Boolean)
    .join(' ')
    .toLowerCase();
}

function shortFingerprint(fingerprint: string | null) {
  return fingerprint ? fingerprint.slice(0, 10) : 'unknown';
}

function formatPercent(value: number) {
  return `${Math.round(value * 100)}%`;
}

function formatDateTime(value: string | null) {
  if (!value) {
    return 'Unknown date';
  }
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString();
}
