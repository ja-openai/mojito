import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import type { ReviewFeedbackPattern } from '../../api/review-feedback';
import { ReviewFeedbackPatternsPanel } from './ReviewFeedbackPatternsPanel';

const mocks = vi.hoisted(() => ({ fetchReviewFeedbackPatterns: vi.fn() }));
vi.mock('../../api/review-feedback', () => mocks);

function pattern(index: number): ReviewFeedbackPattern {
  return {
    locale: ['fr-FR', 'fr-CA', 'de-DE'][index % 3],
    projectId: 100 + index,
    repositoryId: 200 + index,
    model: 'example-model',
    promptVersion: 'sample-prompt',
    category: index % 2 === 0 ? 'QUOTE_STYLE' : 'CASING',
    transformHash: `transform-${index}`,
    distinctStrings: 10,
    reviewerCount: 3,
    opportunities: 20,
    correctionRate: 0.5,
    disputedStrings: 0,
    candidateStatus: index % 4 === 0 ? 'READY_FOR_HUMAN_REVIEW' : 'OBSERVE',
    examples: [
      {
        eventId: index,
        source: `Open sample ${index + 1}`,
        baseline: `Original ${index + 1}`,
        accepted: `Revised ${index + 1}`,
      },
    ],
  };
}

function report(patterns = Array.from({ length: 31 }, (_, index) => pattern(index))) {
  return { computedAt: '2026-01-01T12:00:00Z', windowSize: 200, patterns };
}

function renderPanel() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const result = render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>
        <ReviewFeedbackPatternsPanel />
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return { ...result, queryClient };
}

describe('ReviewFeedbackPatternsPanel', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    mocks.fetchReviewFeedbackPatterns.mockResolvedValue(report());
  });

  it('keeps patterns collapsed and makes results beyond the old 25-row cutoff reachable', async () => {
    const user = userEvent.setup();
    const { container } = renderPanel();

    await screen.findByText('31 of 31 patterns match');
    expect(container.querySelectorAll('details')).toHaveLength(10);
    expect(container.querySelector('details[open]')).toBeNull();
    expect(
      screen.getByText(/latest 200 AI review events, not all-time totals/),
    ).toBeInTheDocument();
    expect(screen.queryByText('Open sample 31')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(screen.getByText('Page 4 of 4')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Next' })).toBeDisabled();
    const lastRow = container.querySelector('summary');
    expect(lastRow).toHaveTextContent('Open sample 31');
    await user.click(lastRow!);
    expect(screen.getByText('Original 31')).toBeVisible();
    expect(screen.getByText('Revised 31')).toBeVisible();
    expect(screen.getByRole('link', { name: 'Project 130' })).toHaveAttribute(
      'href',
      '/review-projects/130',
    );

    await user.selectOptions(screen.getByLabelText('Patterns rows per page'), '50');
    expect(screen.getByText('Page 1 of 1')).toBeInTheDocument();
    expect(container.querySelectorAll('details')).toHaveLength(31);
  });

  it('combines exact locale, category, readiness, and search filters before pagination', async () => {
    const user = userEvent.setup();
    renderPanel();
    await screen.findByText('31 of 31 patterns match');

    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.type(screen.getByRole('searchbox', { name: 'Search patterns' }), 'sample');
    expect(screen.getByText('Page 1 of 4')).toBeInTheDocument();

    await user.selectOptions(screen.getByLabelText('Pattern locale'), 'fr-FR');
    expect(screen.getByText('11 of 31 patterns match')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.selectOptions(screen.getByLabelText('Edit category'), 'QUOTE_STYLE');
    expect(screen.getByText('6 of 31 patterns match')).toBeInTheDocument();
    expect(screen.getByText('Page 1 of 1')).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText('Readiness'), 'ready');
    expect(screen.getByText('3 of 31 patterns match')).toBeInTheDocument();

    await user.clear(screen.getByRole('searchbox', { name: 'Search patterns' }));
    await user.type(screen.getByRole('searchbox', { name: 'Search patterns' }), 'revised 13');
    expect(screen.getByText('1 of 31 patterns match')).toBeInTheDocument();
    expect(screen.getAllByText('Open sample 13')).toHaveLength(2);
    expect(mocks.fetchReviewFeedbackPatterns).toHaveBeenCalledTimes(1);
  });

  it('clears all filters from an empty result and restores the first page', async () => {
    const user = userEvent.setup();
    renderPanel();
    await screen.findByText('31 of 31 patterns match');
    await user.selectOptions(screen.getByLabelText('Pattern locale'), 'fr-CA');
    await user.selectOptions(screen.getByLabelText('Edit category'), 'CASING');
    await user.selectOptions(screen.getByLabelText('Readiness'), 'observing');
    await user.type(screen.getByRole('searchbox', { name: 'Search patterns' }), 'no-such-source');
    expect(screen.getByText('No patterns match these filters.')).toBeInTheDocument();
    expect(screen.getByText('0 of 31 patterns match')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(screen.getByRole('searchbox', { name: 'Search patterns' })).toHaveValue('');
    expect(screen.getByLabelText('Pattern locale')).toHaveValue('');
    expect(screen.getByLabelText('Edit category')).toHaveValue('');
    expect(screen.getByLabelText('Readiness')).toHaveValue('all');
    expect(screen.getByText('31 of 31 patterns match')).toBeInTheDocument();
    expect(screen.getByText('Page 1 of 4')).toBeInTheDocument();
  });

  it('clamps the current page when a refreshed report has fewer patterns', async () => {
    const user = userEvent.setup();
    const { queryClient, container } = renderPanel();
    await screen.findByText('31 of 31 patterns match');
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Next' }));

    act(() => {
      queryClient.setQueryData(['review-feedback-patterns'], report([pattern(0), pattern(1)]));
    });
    await waitFor(() => expect(screen.getByText('Page 1 of 1')).toBeInTheDocument());
    expect(container.querySelectorAll('details')).toHaveLength(2);
    expect(screen.getByRole('button', { name: 'Previous' })).toBeDisabled();
  });

  it('shows a load error with a working retry action', async () => {
    const user = userEvent.setup();
    mocks.fetchReviewFeedbackPatterns.mockRejectedValueOnce(new Error('Unavailable'));
    renderPanel();
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Could not load repeated edit patterns.',
    );
    expect(screen.queryByText('No repeated edit evidence yet.')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('31 of 31 patterns match')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('preserves loaded patterns when a refresh fails', async () => {
    const { queryClient, container } = renderPanel();
    await screen.findByText('31 of 31 patterns match');
    mocks.fetchReviewFeedbackPatterns.mockRejectedValue(new Error('Unavailable'));

    await act(async () => {
      await queryClient.invalidateQueries({ queryKey: ['review-feedback-patterns'] });
    });
    expect(await screen.findByRole('alert')).toHaveTextContent('Showing the last loaded results.');
    expect(container.querySelectorAll('details')).toHaveLength(10);
    expect(screen.getByText('31 of 31 patterns match')).toBeInTheDocument();
  });
});
