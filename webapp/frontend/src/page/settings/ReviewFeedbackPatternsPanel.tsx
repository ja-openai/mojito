import { useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';

import { fetchReviewFeedbackPatterns, type ReviewFeedbackPattern } from '../../api/review-feedback';
import { SearchControl } from '../../components/SearchControl';
import { LearningPagination } from './LearningPagination';

type ReadinessFilter = 'all' | 'ready' | 'observing';

function categoryLabel(category: string) {
  const words = category.replace(/_/g, ' ').toLowerCase();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

function patternSearchText(pattern: ReviewFeedbackPattern) {
  return [
    pattern.locale,
    pattern.category,
    categoryLabel(pattern.category),
    pattern.model,
    pattern.projectId,
    pattern.repositoryId,
    pattern.promptVersion,
    ...pattern.examples.flatMap((example) => [example.source, example.baseline, example.accepted]),
  ]
    .join(' ')
    .toLowerCase();
}

export function ReviewFeedbackPatternsPanel() {
  const [search, setSearch] = useState('');
  const [locale, setLocale] = useState('');
  const [category, setCategory] = useState('');
  const [readiness, setReadiness] = useState<ReadinessFilter>('all');
  const [page, setPage] = useState(0);
  const [pageSize, setPageSize] = useState(10);
  const report = useQuery({
    queryKey: ['review-feedback-patterns'],
    queryFn: fetchReviewFeedbackPatterns,
    staleTime: 60_000,
  });
  const locales = useMemo(
    () =>
      [
        ...new Set([
          ...(report.data?.patterns.map((pattern) => pattern.locale) ?? []),
          ...(locale ? [locale] : []),
        ]),
      ].sort(),
    [report.data, locale],
  );
  const categories = useMemo(
    () =>
      [
        ...new Set([
          ...(report.data?.patterns.map((pattern) => pattern.category) ?? []),
          ...(category ? [category] : []),
        ]),
      ].sort(),
    [report.data, category],
  );
  const patterns = useMemo(() => {
    const query = search.trim().toLowerCase();
    return (report.data?.patterns ?? []).filter(
      (pattern) =>
        (!locale || pattern.locale === locale) &&
        (!category || pattern.category === category) &&
        (readiness === 'all' ||
          (readiness === 'ready'
            ? pattern.candidateStatus === 'READY_FOR_HUMAN_REVIEW'
            : pattern.candidateStatus === 'OBSERVE')) &&
        (!query || patternSearchText(pattern).includes(query)),
    );
  }, [report.data, search, locale, category, readiness]);
  const currentPage = Math.min(page, Math.max(0, Math.ceil(patterns.length / pageSize) - 1));
  useEffect(() => {
    setPage(currentPage);
  }, [currentPage]);
  const hasFilters = Boolean(search || locale || category || readiness !== 'all');

  function clearFilters() {
    setSearch('');
    setLocale('');
    setCategory('');
    setReadiness('all');
    setPage(0);
  }

  return (
    <section className="settings-card" aria-label="Repeated review edits">
      <div className="settings-card__content">
        <h3>Repeated review edits</h3>
        <p className="settings-hint">
          Observations from the latest {report.data?.windowSize ?? 0} AI review events, not all-time
          totals. Counts use distinct strings and reviewers. Candidates require human review and
          never update prompts automatically.
        </p>

        {report.isError ? (
          <div role="alert" className="ai-evaluations-page__error">
            <span>
              {report.data
                ? 'Could not refresh repeated edit patterns. Showing the last loaded results.'
                : 'Could not load repeated edit patterns.'}
            </span>
            <button
              type="button"
              className="settings-button settings-button--secondary"
              disabled={report.isFetching}
              onClick={() => void report.refetch()}
            >
              Retry
            </button>
          </div>
        ) : null}
        {report.isLoading ? <p className="ai-evaluations-page__empty">Loading patterns…</p> : null}

        {report.data ? (
          <>
            <div className="ai-evaluations-page__toolbar">
              <SearchControl
                value={search}
                inputAriaLabel="Search patterns"
                placeholder="Search patterns and examples…"
                onChange={(value) => {
                  setSearch(value);
                  setPage(0);
                }}
              />
              <div className="ai-evaluations-page__filters">
                <label className="settings-field">
                  <span>Pattern locale</span>
                  <select
                    className="settings-input"
                    value={locale}
                    onChange={(event) => {
                      setLocale(event.target.value);
                      setPage(0);
                    }}
                  >
                    <option value="">All locales</option>
                    {locales.map((value) => (
                      <option key={value} value={value}>
                        {value}
                      </option>
                    ))}
                  </select>
                </label>
                <label className="settings-field">
                  <span>Edit category</span>
                  <select
                    className="settings-input"
                    value={category}
                    onChange={(event) => {
                      setCategory(event.target.value);
                      setPage(0);
                    }}
                  >
                    <option value="">All categories</option>
                    {categories.map((value) => (
                      <option key={value} value={value}>
                        {categoryLabel(value)}
                      </option>
                    ))}
                  </select>
                </label>
                <label className="settings-field">
                  <span>Readiness</span>
                  <select
                    className="settings-input"
                    value={readiness}
                    onChange={(event) => {
                      setReadiness(event.target.value as ReadinessFilter);
                      setPage(0);
                    }}
                  >
                    <option value="all">All patterns</option>
                    <option value="ready">Ready for human review</option>
                    <option value="observing">Observing</option>
                  </select>
                </label>
              </div>
            </div>
            <div className="ai-evaluations-page__results-header">
              <span className="settings-hint" aria-live="polite">
                {patterns.length} of {report.data.patterns.length} patterns match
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
            {patterns.length === 0 ? (
              <p className="ai-evaluations-page__empty">
                {report.data.patterns.length === 0
                  ? 'No repeated edit evidence yet.'
                  : 'No patterns match these filters.'}
              </p>
            ) : (
              <div className="ai-evaluations-page__examples">
                {patterns
                  .slice(currentPage * pageSize, (currentPage + 1) * pageSize)
                  .map((pattern) => (
                    <PatternDetails
                      key={`${pattern.projectId}:${pattern.repositoryId ?? 'unknown'}:${pattern.locale}:${pattern.model}:${pattern.promptVersion}:${pattern.category}:${pattern.transformHash}`}
                      pattern={pattern}
                    />
                  ))}
              </div>
            )}
            <LearningPagination
              page={currentPage}
              pageSize={pageSize}
              total={patterns.length}
              onPageChange={setPage}
              onPageSizeChange={(size) => {
                setPageSize(size);
                setPage(0);
              }}
              label="Patterns"
            />
          </>
        ) : null}
      </div>
    </section>
  );
}

function PatternDetails({ pattern }: { pattern: ReviewFeedbackPattern }) {
  const ready = pattern.candidateStatus === 'READY_FOR_HUMAN_REVIEW';
  return (
    <details className="ai-evaluations-page__example ai-evaluations-page__example--pattern">
      <summary>
        <span>{pattern.locale}</span>
        <span>{categoryLabel(pattern.category)}</span>
        <span className="ai-evaluations-page__source-preview" dir="auto">
          {pattern.examples[0]?.source}
        </span>
        <span>
          {pattern.distinctStrings} strings · {pattern.reviewerCount} reviewers
        </span>
        <span className={`ai-evaluations-page__badge ${ready ? 'is-ready' : 'is-observing'}`}>
          {ready ? 'Ready for human review' : 'Observing'}
        </span>
      </summary>
      <div className="ai-evaluations-page__example-body">
        <div className="ai-evaluations-page__example-meta">
          {pattern.projectId == null ? (
            <span>Workbench · Repository {pattern.repositoryId ?? 'unknown'}</span>
          ) : (
            <Link to={`/review-projects/${pattern.projectId}`}>Project {pattern.projectId}</Link>
          )}
          <span>Model {pattern.model}</span>
          <span>Prompt {pattern.promptVersion}</span>
          <span>
            {Math.round(pattern.correctionRate * 100)}% of {pattern.opportunities} reviewed strings
          </span>
          <span>{pattern.disputedStrings} disputed strings</span>
        </div>
        {pattern.examples.map((example) => (
          <div className="ai-evaluations-page__pattern-example" key={example.eventId}>
            <div className="ai-evaluations-page__field">
              <span>Source</span>
              <div dir="auto">{example.source}</div>
            </div>
            <div className="ai-evaluations-page__target-grid">
              <div className="ai-evaluations-page__field">
                <span>AI translation</span>
                <div dir="auto">{example.baseline}</div>
              </div>
              <div className="ai-evaluations-page__field">
                <span>Accepted translation</span>
                <div dir="auto">{example.accepted}</div>
              </div>
            </div>
          </div>
        ))}
      </div>
    </details>
  );
}
