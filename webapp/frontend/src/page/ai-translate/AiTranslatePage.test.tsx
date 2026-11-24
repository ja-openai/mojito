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

const defaultConfig = {
  modelName: 'test-model',
  reasoningEffort: 'medium',
  textVerbosity: 'low',
  relatedStringsType: 'USAGES',
  translateType: 'TRANSLATE',
  statusFilter: 'FOR_TRANSLATION',
  importStatus: 'REVIEW_NEEDED',
};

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

describe('AiTranslatePage', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    mocks.fetchAiTranslateConfig.mockResolvedValue(defaultConfig);
    const completedTask = { id: 10, isAllFinished: true };
    mocks.translateRepository.mockResolvedValue(completedTask);
    mocks.waitForPollableTaskToFinish.mockResolvedValue(completedTask);
  });

  it.each([null, 'NONE', 'USAGES', 'ID_PREFIX', 'ASSET'])(
    'submits %s without replacing the repository default with the global default',
    async (relatedStringsType) => {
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
      fireEvent.click(screen.getByRole('button', { name: 'Locales' }));
      fireEvent.click(screen.getByRole('checkbox', { name: /^French\s*fr\b/ }));
      fireEvent.click(screen.getByRole('button', { name: 'Locales' }));
      fireEvent.click(screen.getByRole('button', { name: 'Start translation' }));

      await screen.findByText('AI translation job 10 finished successfully.');
      expect(mocks.translateRepository).toHaveBeenCalledWith(
        expect.objectContaining({
          repositoryName: 'repository-a',
          relatedStringsType,
          translateType: 'TRANSLATE',
        }),
      );
    },
  );

  it.each(['TRANSLATE', 'TARGET_ONLY_NEW'])(
    'shows and submits Translate when the server returns %s',
    async (translateType) => {
      mocks.fetchAiTranslateConfig.mockResolvedValue({ ...defaultConfig, translateType });
      render(
        <MemoryRouter initialEntries={['/ai-translate?repositoryId=1']}>
          <AiTranslatePage />
        </MemoryRouter>,
      );
      await waitFor(() =>
        expect(screen.getByLabelText('Model override')).toHaveValue('test-model'),
      );

      const translationMode = screen.getByRole('combobox', { name: 'Translate type' });
      expect(translationMode).toHaveDisplayValue('Translate');
      expect(translationMode).toHaveValue('TRANSLATE');
      expect(screen.queryByRole('option', { name: 'TARGET_ONLY_NEW' })).not.toBeInTheDocument();
      expect(screen.getAllByRole('option', { name: 'Translate' })).toHaveLength(1);

      fireEvent.click(screen.getByRole('button', { name: 'Locales' }));
      fireEvent.click(screen.getByRole('checkbox', { name: /^French\s*fr\b/ }));
      fireEvent.click(screen.getByRole('button', { name: 'Locales' }));
      fireEvent.click(screen.getByRole('button', { name: 'Start translation' }));

      await screen.findByText('AI translation job 10 finished successfully.');
      expect(mocks.translateRepository).toHaveBeenCalledWith(
        expect.objectContaining({ translateType: 'TRANSLATE' }),
      );
    },
  );
});
