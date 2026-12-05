import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { AiTranslatePage } from './AiTranslatePage';

const mocks = vi.hoisted(() => ({
  fetchAiTranslateConfig: vi.fn(),
  fetchRepositoryTranslationDefaults: vi.fn(),
  fetchAiTranslateReport: vi.fn(),
  fetchAiTranslateReportLocale: vi.fn(),
  fetchAiTranslateReportPath: vi.fn(),
  translateRepository: vi.fn(),
  waitForPollableTaskToFinish: vi.fn(),
}));

vi.mock(import('../../api/ai-translate'), async (original) => ({
  ...(await original()),
  ...mocks,
}));
vi.mock('../../hooks/useRepositories', () => ({
  useRepositories: () => ({
    data: [
      {
        id: 1,
        name: 'repository-a',
        repositoryLocales: [
          { locale: { bcp47Tag: 'fr' }, parentLocale: { locale: { bcp47Tag: 'en' } } },
        ],
      },
    ],
    isLoading: false,
  }),
}));
vi.mock('../workbench/useWorkbenchCollections', () => ({
  useWorkbenchCollections: () => ({ collections: [] }),
}));

function renderPage() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={['/ai-translate?repositoryId=1']}>
        <AiTranslatePage />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('AiTranslatePage related strings', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    mocks.fetchRepositoryTranslationDefaults.mockResolvedValue({
      recommendationMode: 'AUTO',
      recommendationStatus: null,
      effectiveTranslateType: 'TARGET_ONLY_NEW',
      effectiveRelatedStringsType: 'USAGES',
    });
    mocks.fetchAiTranslateConfig.mockResolvedValue({
      modelName: 'test-model',
      reasoningEffort: 'medium',
      textVerbosity: 'low',
      relatedStringsType: 'USAGES',
      translateType: 'TARGET_ONLY_DOCUMENT_V1',
      statusFilter: 'FOR_TRANSLATION',
      importStatus: 'REVIEW_NEEDED',
    });
    const completedTask = { id: 10, isAllFinished: true };
    mocks.translateRepository.mockResolvedValue(completedTask);
    mocks.waitForPollableTaskToFinish.mockResolvedValue(completedTask);
  });

  it.each([
    ['AUTO', null, 'If the check is inconclusive'],
    ['AUTO_WITH_HINT', null, 'If the check is inconclusive'],
    [
      'AUTO_WITH_HINT',
      'INCONCLUSIVE',
      'The last check found no clear recommendation. The repository’s hint applies',
    ],
    ['AUTO', 'CONFIDENT', 'The last check found a clear recommendation.'],
    ['MANUAL', null, 'Manual mode uses the repository’s saved settings'],
  ])(
    'shows the effective pair for %s after assessment %s',
    async (recommendationMode, recommendationStatus, status) => {
      mocks.fetchRepositoryTranslationDefaults.mockResolvedValue({
        recommendationMode,
        recommendationStatus,
        effectiveTranslateType: 'TARGET_ONLY_DOCUMENT_V1',
        effectiveRelatedStringsType: 'ASSET',
      });
      renderPage();
      const summary = await screen.findByRole('status', {
        name: 'Repository translation defaults',
      });
      await waitFor(() => expect(summary).toHaveTextContent(status));
      expect(summary).toHaveTextContent('Document context (v1) with Same asset.');
      expect(mocks.fetchRepositoryTranslationDefaults).toHaveBeenCalledExactlyOnceWith(1);
    },
  );

  it.each([
    [null, null],
    ['NONE', null],
    ['USAGES', 'TARGET_ONLY_NEW'],
    ['ID_PREFIX', null],
    ['ASSET', 'TARGET_ONLY_DOCUMENT_V1'],
  ])(
    'submits related strings %s and translation mode %s',
    async (relatedStringsType, translateType) => {
      renderPage();
      await waitFor(() =>
        expect(screen.getByLabelText('Model override')).toHaveValue('test-model'),
      );

      const relatedStrings = screen.getByRole('combobox', { name: /^Related strings/ });
      expect(relatedStrings).toHaveDisplayValue('Repository default');
      if (relatedStringsType !== null) {
        fireEvent.change(relatedStrings, { target: { value: relatedStringsType } });
      }
      const mode = screen.getByRole('combobox', { name: 'Translation mode' });
      expect(mode).toHaveDisplayValue('Repository default');
      if (translateType) {
        fireEvent.change(mode, { target: { value: translateType } });
      }
      if (relatedStringsType && translateType) {
        expect(
          screen.queryByRole('status', { name: 'Repository translation defaults' }),
        ).not.toBeInTheDocument();
      }
      fireEvent.click(screen.getByRole('button', { name: 'Locales' }));
      fireEvent.click(screen.getByRole('checkbox', { name: /^French\s*fr\b/ }));
      fireEvent.click(screen.getByRole('button', { name: 'Locales' }));
      fireEvent.click(screen.getByRole('button', { name: 'Start translation' }));

      await screen.findByText('AI translation job 10 finished successfully.');
      expect(mocks.translateRepository).toHaveBeenCalledWith(
        expect.objectContaining({
          repositoryName: 'repository-a',
          relatedStringsType,
          translateType,
        }),
      );
    },
  );
});
