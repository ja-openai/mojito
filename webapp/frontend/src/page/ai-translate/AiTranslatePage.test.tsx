import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { AiTranslatePage } from './AiTranslatePage';

const mocks = vi.hoisted(() => ({
  fetchAiTranslateConfig: vi.fn(),
  fetchAiTranslateReport: vi.fn(),
  fetchAiTranslateReportLocale: vi.fn(),
  fetchAiTranslateReportPath: vi.fn(),
  translateRepository: vi.fn(),
  waitForPollableTaskToFinish: vi.fn(),
}));

vi.mock('../../api/ai-translate', () => mocks);
vi.mock('../../hooks/useRepositories', () => ({
  useRepositories: () => ({
    data: [
      {
        id: 1,
        name: 'repository-a',
        repositoryLocales: [{ locale: { bcp47Tag: 'fr' }, parentLocale: { bcp47Tag: 'en' } }],
      },
    ],
    isLoading: false,
  }),
}));
vi.mock('../workbench/useWorkbenchCollections', () => ({
  useWorkbenchCollections: () => ({ collections: [] }),
}));

describe('AiTranslatePage related strings', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    mocks.fetchAiTranslateConfig.mockResolvedValue({
      modelName: 'test-model',
      reasoningEffort: 'medium',
      textVerbosity: 'low',
      relatedStringsType: 'USAGES',
      translateType: 'TARGET_ONLY_NEW',
      statusFilter: 'FOR_TRANSLATION',
      importStatus: 'REVIEW_NEEDED',
    });
    const completedTask = { id: 10, isAllFinished: true };
    mocks.translateRepository.mockResolvedValue(completedTask);
    mocks.waitForPollableTaskToFinish.mockResolvedValue(completedTask);
  });

  it.each([
    [null, null],
    ['NONE', null],
    ['USAGES', null],
    ['ID_PREFIX', null],
    ['ASSET', 'TARGET_ONLY_DOCUMENT_V1'],
  ])(
    'submits related strings %s and translation mode %s',
    async (relatedStringsType, translateType) => {
      render(
        <MemoryRouter initialEntries={['/ai-translate?repositoryId=1']}>
          <AiTranslatePage />
        </MemoryRouter>,
      );
      await waitFor(() =>
        expect(screen.getByLabelText('Model override')).toHaveValue('test-model'),
      );

      const relatedStrings = screen.getByRole('combobox', { name: /^Related strings/ });
      expect(relatedStrings).toHaveDisplayValue('Repository default');
      if (relatedStringsType !== null) {
        fireEvent.change(relatedStrings, { target: { value: relatedStringsType } });
      }
      const mode = screen.getByRole('combobox', { name: 'Translation mode' });
      expect(mode).toHaveDisplayValue('Text units (v1)');
      if (translateType) {
        fireEvent.change(mode, { target: { value: translateType } });
        expect(mode).toHaveDisplayValue('Document context (v1)');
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
          translateType: translateType ?? 'TARGET_ONLY_NEW',
        }),
      );
    },
  );
});
