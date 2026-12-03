import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import type { ApiAiTranslateAutomationConfig } from '../../api/ai-translate-automation';
import { AdminAiTranslateAutomationPage } from './AdminAiTranslateAutomationPage';

const mocks = vi.hoisted(() => ({
  fetchAiTranslateAutomationConfig: vi.fn(),
  fetchAiTranslateAutomationRuns: vi.fn(),
  fetchAiTranslateLineageAttempts: vi.fn(),
  updateAiTranslateAutomationConfig: vi.fn(),
  runAiTranslateAutomationNow: vi.fn(),
}));

vi.mock('../../api/ai-translate-automation', () => mocks);
vi.mock('../../hooks/useUser', () => ({ useUser: () => ({ role: 'ROLE_ADMIN' }) }));
vi.mock('../../hooks/useLocales', () => ({
  useLocales: () => ({ data: [{ bcp47Tag: 'fr' }] }),
}));
vi.mock('../../hooks/useRepositories', () => ({
  useRepositories: () => ({
    data: [
      {
        id: 1,
        name: 'First repository',
        repositoryLocales: [{ locale: { bcp47Tag: 'fr' }, parentLocale: { bcp47Tag: 'en' } }],
      },
      { id: 2, name: 'Second repository', repositoryLocales: [] },
    ],
  }),
}));

const config: ApiAiTranslateAutomationConfig = {
  enabled: true,
  repositoryIds: [],
  excludedRepositoryIds: [2],
  excludedLocaleTagsByRepositoryId: { '1': ['fr'], '2': ['ja'] },
  relatedStringsTypeByRepositoryId: {},
  sourceTextMaxCountPerLocale: 100,
  cronExpression: null,
};

function renderPage() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>
        <AdminAiTranslateAutomationPage />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

async function clearFirstRepositoryExclusions() {
  const repositoryButton = await screen.findByRole('button', {
    name: 'Edit locale exclusions for First repository',
  });
  await waitFor(() => expect(repositoryButton).toBeEnabled());
  fireEvent.click(repositoryButton);
  const localeButton = screen.getByRole('button', {
    name: 'Select automatic AI translation excluded locales',
  });
  fireEvent.click(localeButton);
  fireEvent.click(screen.getByRole('button', { name: 'Clear locale selection' }));
  fireEvent.click(localeButton);
}

async function addTranslationContext(repositoryName: string, mode: string) {
  const repositoryButton = screen.getByRole('button', {
    name: 'Choose repository for translation context',
  });
  await waitFor(() => expect(repositoryButton).toBeEnabled());
  fireEvent.click(repositoryButton);
  fireEvent.click(screen.getByRole('button', { name: repositoryName }));
  fireEvent.click(
    screen.getByRole('button', { name: `Choose translation context for ${repositoryName}` }),
  );
  fireEvent.click(screen.getByRole('button', { name: new RegExp(`^${mode} —`) }));
}

describe('AdminAiTranslateAutomationPage', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    mocks.fetchAiTranslateAutomationConfig.mockResolvedValue(config);
    mocks.fetchAiTranslateAutomationRuns.mockResolvedValue([]);
    mocks.updateAiTranslateAutomationConfig.mockImplementation(
      (next: ApiAiTranslateAutomationConfig) => {
        mocks.fetchAiTranslateAutomationConfig.mockResolvedValue(next);
        return Promise.resolve(next);
      },
    );
  });

  it('saves locale exclusions with the existing automation settings and retains out-of-scope rules', async () => {
    renderPage();
    const repositoryButton = await screen.findByRole('button', {
      name: 'Edit locale exclusions for First repository',
    });
    await waitFor(() => expect(repositoryButton).toBeEnabled());
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    expect(
      screen.getByRole('listitem', { name: 'Locale exclusions for Second repository' }),
    ).toHaveTextContent('ja');
    fireEvent.click(repositoryButton);
    const localeButton = screen.getByRole('button', {
      name: 'Select automatic AI translation excluded locales',
    });
    fireEvent.click(localeButton);
    expect(screen.getByRole('checkbox', { name: /^French\s*fr\b/ })).toBeChecked();
    fireEvent.click(screen.getByRole('button', { name: 'Clear locale selection' }));
    fireEvent.click(localeButton);
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled();
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));

    await screen.findByText('Settings saved.');
    expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenCalledWith(
      { ...config, excludedLocaleTagsByRepositoryId: { '2': ['ja'] } },
      expect.anything(),
    );
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
  });

  it('only offers included repositories in include mode', async () => {
    mocks.fetchAiTranslateAutomationConfig.mockResolvedValue({
      ...config,
      repositoryIds: [1],
      excludedRepositoryIds: [],
      excludedLocaleTagsByRepositoryId: {},
    });
    renderPage();
    const button = screen.getByRole('button', {
      name: 'Choose repository for automatic AI locale exclusions',
    });
    await waitFor(() => expect(button).toBeEnabled());
    fireEvent.click(button);
    expect(screen.getByRole('button', { name: 'First repository' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Second repository' })).not.toBeInTheDocument();
  });

  it('saves multiple repository exclusions and shows them after a fresh page load', async () => {
    mocks.fetchAiTranslateAutomationConfig.mockResolvedValue({
      ...config,
      excludedRepositoryIds: [],
      excludedLocaleTagsByRepositoryId: { '1': ['fr'] },
    });
    const page = renderPage();
    expect(
      await screen.findByRole('listitem', { name: 'Locale exclusions for First repository' }),
    ).toHaveTextContent('fr');
    fireEvent.click(
      screen.getByRole('button', { name: 'Choose repository for automatic AI locale exclusions' }),
    );
    fireEvent.click(screen.getByRole('button', { name: 'Second repository' }));
    fireEvent.click(
      screen.getByRole('button', { name: 'Select automatic AI translation excluded locales' }),
    );
    fireEvent.click(screen.getByRole('button', { name: 'Show all locales' }));
    fireEvent.click(screen.getByRole('checkbox', { name: /^French\s*fr\b/ }));
    fireEvent.click(
      screen.getByRole('button', { name: 'Select automatic AI translation excluded locales' }),
    );
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenCalledWith(
      {
        ...config,
        excludedRepositoryIds: [],
        excludedLocaleTagsByRepositoryId: { '1': ['fr'], '2': ['fr'] },
      },
      expect.anything(),
    );

    page.unmount();
    renderPage();
    expect(
      await screen.findByRole('listitem', { name: 'Locale exclusions for First repository' }),
    ).toHaveTextContent('fr');
    expect(
      screen.getByRole('listitem', { name: 'Locale exclusions for Second repository' }),
    ).toHaveTextContent('fr');
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
  });

  it('keeps excluded repositories visible with inactive rules after reload', async () => {
    renderPage();
    const rule = await screen.findByRole('listitem', {
      name: 'Locale exclusions for Second repository',
    });
    expect(within(rule).getByText('ja')).toBeInTheDocument();
    expect(
      within(rule).getByText('Inactive: outside the current repository scope.'),
    ).toBeInTheDocument();
    expect(
      screen.getByRole('listitem', { name: 'Locale exclusions for First repository' }),
    ).not.toHaveTextContent('Inactive');
  });

  it('keeps Save and locale editing disabled while a save is pending', async () => {
    let resolveSave!: (next: ApiAiTranslateAutomationConfig) => void;
    const savePromise = new Promise<ApiAiTranslateAutomationConfig>((resolve) => {
      resolveSave = resolve;
    });
    mocks.updateAiTranslateAutomationConfig.mockReturnValue(savePromise);
    renderPage();
    await clearFirstRepositoryExclusions();
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenCalledOnce());
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    expect(
      screen.getByRole('button', { name: 'Select automatic AI translation excluded locales' }),
    ).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Run now' })).toBeDisabled();

    const savedConfig = { ...config, excludedLocaleTagsByRepositoryId: { '2': ['ja'] } };
    mocks.fetchAiTranslateAutomationConfig.mockResolvedValue(savedConfig);
    await act(async () => {
      resolveSave(savedConfig);
      await savePromise;
    });
    expect(await screen.findByText('Settings saved.')).toBeInTheDocument();
  });

  it('keeps a failed save visible and retains the locale draft for retry', async () => {
    mocks.updateAiTranslateAutomationConfig.mockRejectedValueOnce(
      new Error('Could not save exclusions'),
    );
    renderPage();
    await clearFirstRepositoryExclusions();
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Could not save exclusions')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled();
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenLastCalledWith(
      { ...config, excludedLocaleTagsByRepositoryId: { '2': ['ja'] } },
      expect.anything(),
    );
    expect(screen.queryByText('Could not save exclusions')).not.toBeInTheDocument();
  });

  it('keeps locale editing disabled when loading settings fails', async () => {
    mocks.fetchAiTranslateAutomationConfig.mockRejectedValue(new Error('Settings unavailable'));
    renderPage();
    expect(await screen.findByText('Settings unavailable')).toBeInTheDocument();
    expect(
      screen.getByRole('button', { name: 'Choose repository for automatic AI locale exclusions' }),
    ).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    expect(mocks.updateAiTranslateAutomationConfig).not.toHaveBeenCalled();
  });

  it('saves the document default and can switch future runs back to text units', async () => {
    const page = renderPage();
    const mode = screen.getByRole('button', { name: 'Default translation mode' });
    await waitFor(() => expect(mode).toBeEnabled());
    expect(mode).toHaveTextContent('Text units (v1)');
    fireEvent.click(mode);
    fireEvent.click(screen.getByRole('button', { name: 'Document context (v1)' }));
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenCalledWith(
      { ...config, translateType: 'TARGET_ONLY_DOCUMENT_V1' },
      expect.anything(),
    );
    page.unmount();
    renderPage();
    const saved = screen.getByRole('button', { name: 'Default translation mode' });
    await waitFor(() => expect(saved).toHaveTextContent('Document context (v1)'));
    fireEvent.click(saved);
    fireEvent.click(screen.getByRole('button', { name: 'Text units (v1)' }));
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenLastCalledWith(
      { ...config, translateType: 'TARGET_ONLY_NEW' },
      expect.anything(),
    );
  });

  it('shows the default when the backend omits translation context overrides', async () => {
    mocks.fetchAiTranslateAutomationConfig.mockResolvedValue({
      ...config,
      relatedStringsTypeByRepositoryId: undefined,
    });
    renderPage();
    const repositoryButton = screen.getByRole('button', {
      name: 'Choose repository for translation context',
    });
    await waitFor(() => expect(repositoryButton).toBeEnabled());
    expect(screen.getByText('No translation context overrides configured.')).toBeInTheDocument();
    expect(screen.getByText(/The default is USAGES/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
  });

  it('adds ASSET and ID_PREFIX overrides, saves them, and displays them after reload', async () => {
    const page = renderPage();
    await addTranslationContext('First repository', 'ASSET');
    await addTranslationContext('Second repository', 'ID_PREFIX');
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled();
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenCalledWith(
      { ...config, relatedStringsTypeByRepositoryId: { '1': 'ASSET', '2': 'ID_PREFIX' } },
      expect.anything(),
    );
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();

    page.unmount();
    renderPage();
    expect(
      await screen.findByRole('button', { name: 'Translation context for First repository' }),
    ).toHaveTextContent('ASSET — Same asset');
    expect(
      screen.getByRole('button', { name: 'Translation context for Second repository' }),
    ).toHaveTextContent('ID_PREFIX — Shared ID prefix within this asset');
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
  });

  it('changes a saved override to NONE without changing another repository', async () => {
    mocks.fetchAiTranslateAutomationConfig.mockResolvedValue({
      ...config,
      relatedStringsTypeByRepositoryId: { '1': 'ASSET', '2': 'USAGES' },
    });
    renderPage();
    fireEvent.click(
      await screen.findByRole('button', { name: 'Translation context for First repository' }),
    );
    fireEvent.click(screen.getByRole('button', { name: 'NONE — No related strings' }));
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenCalledWith(
      { ...config, relatedStringsTypeByRepositoryId: { '1': 'NONE', '2': 'USAGES' } },
      expect.anything(),
    );
  });

  it('removes an override to restore USAGES and keeps unavailable repository rules', async () => {
    mocks.fetchAiTranslateAutomationConfig.mockResolvedValue({
      ...config,
      relatedStringsTypeByRepositoryId: { '1': 'ASSET', '99': 'NONE' },
    });
    renderPage();
    expect(
      await screen.findByRole('button', { name: 'Translation context for Repository #99' }),
    ).toHaveTextContent('NONE — No related strings');
    expect(
      screen.getByRole('button', { name: 'Translation context for Repository #99' }),
    ).toBeDisabled();
    expect(
      screen.getByRole('button', { name: 'Remove translation context for Repository #99' }),
    ).toBeEnabled();
    fireEvent.click(
      screen.getByRole('button', { name: 'Remove translation context for First repository' }),
    );
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenCalledWith(
      { ...config, relatedStringsTypeByRepositoryId: { '99': 'NONE' } },
      expect.anything(),
    );
    expect(
      screen.queryByRole('button', { name: 'Translation context for First repository' }),
    ).not.toBeInTheDocument();
  });

  it('offers all repositories for context and preserves rules when automation scope changes', async () => {
    mocks.fetchAiTranslateAutomationConfig.mockResolvedValue({
      ...config,
      repositoryIds: [1],
      excludedRepositoryIds: [],
      relatedStringsTypeByRepositoryId: { '1': 'ASSET' },
    });
    renderPage();
    await addTranslationContext('Second repository', 'NONE');
    fireEvent.click(
      screen.getByRole('radio', { name: /All eligible repositories except exclusions/ }),
    );
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenCalledWith(
      {
        ...config,
        excludedRepositoryIds: [],
        relatedStringsTypeByRepositoryId: { '1': 'ASSET', '2': 'NONE' },
      },
      expect.anything(),
    );
  });

  it('disables context editing and removal while a save is pending', async () => {
    let resolveSave!: (next: ApiAiTranslateAutomationConfig) => void;
    const savePromise = new Promise<ApiAiTranslateAutomationConfig>((resolve) => {
      resolveSave = resolve;
    });
    mocks.updateAiTranslateAutomationConfig.mockReturnValue(savePromise);
    renderPage();
    await addTranslationContext('First repository', 'ASSET');
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenCalledOnce());
    for (const name of [
      'Choose repository for translation context',
      'Translation context for First repository',
      'Remove translation context for First repository',
      'Save',
      'Run now',
    ]) {
      expect(screen.getByRole('button', { name })).toBeDisabled();
    }
    const savedConfig = { ...config, relatedStringsTypeByRepositoryId: { '1': 'ASSET' } };
    mocks.fetchAiTranslateAutomationConfig.mockResolvedValue(savedConfig);
    await act(async () => {
      resolveSave(savedConfig);
      await savePromise;
    });
    expect(await screen.findByText('Settings saved.')).toBeInTheDocument();
  });

  it('disables context editing while loading settings and after a load failure', async () => {
    mocks.fetchAiTranslateAutomationConfig.mockRejectedValue(new Error('Settings unavailable'));
    renderPage();
    expect(
      screen.getByRole('button', { name: 'Choose repository for translation context' }),
    ).toBeDisabled();
    await screen.findByText('Settings unavailable');
    expect(
      screen.getByRole('button', { name: 'Choose repository for translation context' }),
    ).toBeDisabled();
  });
});
