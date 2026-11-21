import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import type { ApiAiTranslateEvaluationExample } from '../../api/ai-translate-evaluations';
import { AdminAiTranslateEvaluationsPage } from './AdminAiTranslateEvaluationsPage';

const mocks = vi.hoisted(() => ({
  fetchAiTranslateEvaluations: vi.fn(),
  fetchReviewFeedbackPatterns: vi.fn(),
}));
vi.mock('../../api/ai-translate-evaluations', () => mocks);
vi.mock('../../api/review-feedback', () => mocks);
vi.mock('../../hooks/useUser', () => ({ useUser: () => ({ role: 'ROLE_ADMIN' }) }));

function example(
  index: number,
  overrides: Partial<ApiAiTranslateEvaluationExample> = {},
): ApiAiTranslateEvaluationExample {
  return {
    attemptId: index,
    reviewedAt: '2026-08-26T10:15:30Z',
    reviewProjectId: 10,
    repositoryId: 20,
    repositoryName: 'sample-repository',
    tmTextUnitId: index,
    textUnitName: `greeting-${index}`,
    source: `Greeting ${index}`,
    sourceDescription: 'Greeting',
    localeTag: 'fr-FR',
    model: 'example-model',
    promptFingerprint: '0123456789abcdef',
    reasoningEffort: 'medium',
    textVerbosity: 'low',
    aiTarget: 'Salut',
    acceptedTarget: 'Bonjour',
    decisionNotes: 'Use the standard greeting.',
    exactAccepted: false,
    normalizedEditDistance: 0.57,
    ...overrides,
  };
}

function report(examples: ApiAiTranslateEvaluationExample[]) {
  const summary = {
    reviewedCount: examples.length,
    exactAcceptedCount: examples.filter((entry) => entry.exactAccepted).length,
    editedCount: examples.filter((entry) => !entry.exactAccepted).length,
    exactAcceptanceRate: 0.5,
    averageNormalizedEditDistance: 0.25,
  };
  return {
    summary,
    cohorts: [
      {
        promptFingerprint: '0123456789abcdef',
        model: 'example-model',
        reasoningEffort: 'medium',
        textVerbosity: 'low',
        localeTag: 'fr-FR',
        summary,
      },
    ],
    examples,
  };
}

function renderPage() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>
        <AdminAiTranslateEvaluationsPage />
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return queryClient;
}

async function openTranslations() {
  const user = userEvent.setup();
  await user.click(screen.getByRole('button', { name: 'Reviewed translations' }));
  return user;
}

function pagination() {
  return within(screen.getByRole('navigation', { name: 'Reviewed translations pagination' }));
}

describe('AdminAiTranslateEvaluationsPage', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    mocks.fetchReviewFeedbackPatterns.mockResolvedValue({
      computedAt: null,
      windowSize: 0,
      patterns: [],
    });
    mocks.fetchAiTranslateEvaluations.mockResolvedValue(
      report([
        example(1),
        example(2, {
          source: 'Thanks',
          aiTarget: 'Merci',
          acceptedTarget: 'Merci',
          exactAccepted: true,
          decisionNotes: null,
        }),
      ]),
    );
  });

  it('separates views, defers evaluations, and expands evidence on demand', async () => {
    renderPage();
    expect(screen.getByRole('button', { name: 'Repeated edits' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
    expect(mocks.fetchAiTranslateEvaluations).not.toHaveBeenCalled();
    const user = await openTranslations();
    expect(await screen.findByText('1 of 2 translations match')).toBeInTheDocument();
    expect(screen.getByText('Salut')).not.toBeVisible();
    await user.click(screen.getByText('Greeting 1', { selector: 'summary span' }));
    expect(screen.getByText('Salut')).toBeVisible();
    expect(screen.getByText('Bonjour')).toBeVisible();
    expect(screen.queryByText('Merci')).not.toBeInTheDocument();
    await user.click(screen.getByText('Window summary and prompt cohorts'));
    expect(screen.getByText('All 2 reviewed translations')).toBeVisible();
    expect(screen.getByText('0123456789')).toBeVisible();
    expect(screen.getByText(/do not change with the filters below/)).toBeVisible();
  });

  it('paginates all loaded examples and resets when filters or page size change', async () => {
    mocks.fetchAiTranslateEvaluations.mockResolvedValue(
      report(Array.from({ length: 28 }, (_, i) => example(i + 1))),
    );
    renderPage();
    const user = await openTranslations();
    expect(await screen.findByText('1–10 of 28')).toBeInTheDocument();
    expect(pagination().getByRole('button', { name: 'Previous' })).toBeDisabled();
    await user.click(pagination().getByRole('button', { name: 'Next' }));
    await user.click(pagination().getByRole('button', { name: 'Next' }));
    expect(screen.getByText('Greeting 28', { selector: 'summary span' })).toBeInTheDocument();
    expect(pagination().getByRole('button', { name: 'Next' })).toBeDisabled();
    await user.selectOptions(screen.getByLabelText('Reviewed translations rows per page'), '25');
    expect(pagination().getByText('Page 1 of 2')).toBeInTheDocument();
    expect(screen.getByText('Greeting 25', { selector: 'summary span' })).toBeInTheDocument();
    await user.click(pagination().getByRole('button', { name: 'Next' }));
    await user.type(
      screen.getByRole('searchbox', { name: 'Search reviewed translations' }),
      'Greeting 1',
    );
    expect(pagination().getByText('Page 1 of 1')).toBeInTheDocument();
    expect(screen.getByText('11 of 28 translations match')).toBeInTheDocument();
    expect(screen.getByText('Greeting 1', { selector: 'summary span' })).toBeInTheDocument();
    expect(mocks.fetchAiTranslateEvaluations).toHaveBeenCalledTimes(1);
  });

  it('combines exact locale, repository, outcome and text filters across pages', async () => {
    const entries = Array.from({ length: 12 }, (_, i) => example(i + 1));
    entries.push(
      example(13, {
        source: 'Account settings',
        localeTag: 'fr-CA',
        repositoryId: 21,
        repositoryName: 'demo-catalog',
        exactAccepted: true,
        decisionNotes: 'Preferred terminology',
      }),
    );
    entries.push(
      example(14, {
        source: 'Profile settings',
        localeTag: 'fr-FR',
        repositoryId: 21,
        repositoryName: 'demo-catalog',
        exactAccepted: true,
        decisionNotes: 'Preferred terminology',
      }),
    );
    mocks.fetchAiTranslateEvaluations.mockResolvedValue(report(entries));
    renderPage();
    const user = await openTranslations();
    await screen.findByText('1–10 of 12');
    await user.click(pagination().getByRole('button', { name: 'Next' }));
    await user.selectOptions(screen.getByLabelText('Locale'), 'fr-CA');
    expect(screen.getByText('No translations match these filters.')).toBeVisible();
    await user.selectOptions(screen.getByLabelText('Outcome'), 'exact');
    await user.selectOptions(screen.getByLabelText('Repository'), '21');
    await user.type(
      screen.getByRole('searchbox', { name: 'Search reviewed translations' }),
      'terminology',
    );
    expect(screen.getByText('1 of 14 translations match')).toBeInTheDocument();
    expect(screen.getByText('Account settings', { selector: 'summary span' })).toBeInTheDocument();
    expect(screen.queryByText('Profile settings')).not.toBeInTheDocument();
    expect(pagination().getByText('Page 1 of 1')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Repeated edits' }));
    expect(
      screen.queryByRole('searchbox', { name: 'Search reviewed translations' }),
    ).not.toBeInTheDocument();
    await openTranslations();
    expect(screen.getByLabelText('Locale')).toHaveValue('fr-CA');
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(screen.getByText('14 of 14 translations match')).toBeInTheDocument();
    expect(screen.getByLabelText('Locale')).toHaveValue('');
  });

  it('clamps the page after a report shrinks and preserves data on refresh failure', async () => {
    mocks.fetchAiTranslateEvaluations.mockResolvedValue(
      report(Array.from({ length: 11 }, (_, i) => example(i + 1))),
    );
    const client = renderPage();
    const user = await openTranslations();
    await screen.findByText('1–10 of 11');
    await user.click(pagination().getByRole('button', { name: 'Next' }));
    mocks.fetchAiTranslateEvaluations.mockResolvedValue(report([example(1)]));
    await act(async () => {
      await client.invalidateQueries({ queryKey: ['ai-translate-evaluations'] });
    });
    expect(await screen.findByText('Greeting 1', { selector: 'summary span' })).toBeInTheDocument();
    expect(pagination().getByText('1–1 of 1')).toBeInTheDocument();
    mocks.fetchAiTranslateEvaluations.mockRejectedValue(new Error('Unavailable'));
    await act(async () => {
      await client.invalidateQueries({ queryKey: ['ai-translate-evaluations'] });
    });
    expect(await screen.findByRole('alert')).toHaveTextContent('Showing the last loaded results');
    expect(screen.getByText('Greeting 1', { selector: 'summary span' })).toBeInTheDocument();
  });

  it('retries failed evaluations without blocking repeated edits', async () => {
    mocks.fetchAiTranslateEvaluations.mockRejectedValue(new Error('Unavailable'));
    renderPage();
    const user = await openTranslations();
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Could not load evaluation evidence.',
    );
    await user.click(screen.getByRole('button', { name: 'Repeated edits' }));
    expect(screen.getByText('No repeated edit evidence yet.')).toBeVisible();
    await openTranslations();
    mocks.fetchAiTranslateEvaluations.mockResolvedValue(
      report([example(1), example(2, { exactAccepted: true })]),
    );
    await user.click(await screen.findByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('1 of 2 translations match')).toBeInTheDocument();
  });

  it('distinguishes an empty report from no matching filters', async () => {
    mocks.fetchAiTranslateEvaluations.mockResolvedValue({ ...report([]), cohorts: [] });
    renderPage();
    await openTranslations();
    expect(await screen.findByText('No reviewed AI translations yet.')).toBeVisible();
    expect(screen.queryByText('No translations match these filters.')).not.toBeInTheDocument();
    expect(pagination().getByRole('button', { name: 'Next' })).toBeDisabled();
  });
});
