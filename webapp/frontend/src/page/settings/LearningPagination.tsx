type Props = {
  label: string;
  page: number;
  pageSize: number;
  total: number;
  onPageChange: (page: number) => void;
  onPageSizeChange: (pageSize: number) => void;
};

export function LearningPagination({
  label,
  page,
  pageSize,
  total,
  onPageChange,
  onPageSizeChange,
}: Props) {
  const pageCount = Math.max(1, Math.ceil(total / pageSize));
  return (
    <nav className="ai-evaluations-page__pagination" aria-label={`${label} pagination`}>
      <span className="settings-hint" aria-live="polite">
        {total === 0
          ? '0 results'
          : `${page * pageSize + 1}–${Math.min((page + 1) * pageSize, total)} of ${total}`}
      </span>
      <label className="ai-evaluations-page__page-size">
        Rows per page
        <select
          className="settings-input"
          aria-label={`${label} rows per page`}
          value={pageSize}
          onChange={(event) => onPageSizeChange(Number(event.target.value))}
        >
          {[10, 25, 50].map((size) => (
            <option key={size} value={size}>
              {size}
            </option>
          ))}
        </select>
      </label>
      <div className="ai-evaluations-page__page-buttons">
        <button
          type="button"
          className="settings-button settings-button--secondary"
          disabled={page === 0}
          onClick={() => onPageChange(page - 1)}
        >
          Previous
        </button>
        <span className="settings-hint">
          Page {page + 1} of {pageCount}
        </span>
        <button
          type="button"
          className="settings-button settings-button--secondary"
          disabled={page + 1 >= pageCount}
          onClick={() => onPageChange(page + 1)}
        >
          Next
        </button>
      </div>
    </nav>
  );
}
