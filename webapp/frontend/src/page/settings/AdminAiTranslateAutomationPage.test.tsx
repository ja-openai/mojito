import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import type {
  ApiAiTranslateAutomationConfig,
  ApiAiTranslateAutomationConfigUpdate,
} from '../../api/ai-translate-automation';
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
        repositoryLocales: [
          { locale: { bcp47Tag: 'fr' }, parentLocale: { locale: { bcp47Tag: 'en' } } },
        ],
      },
      { id: 2, name: 'Second repository', repositoryLocales: [] },
    ],
  }),
}));

const automationSettings = {
  enabled: true,
  repositoryIds: [],
  excludedRepositoryIds: [2],
  excludedLocaleTagsByRepositoryId: { '1': ['fr'], '2': ['ja'] },
  sourceTextMaxCountPerLocale: 100,
  cronExpression: null,
};
const config: ApiAiTranslateAutomationConfig = {
  ...automationSettings,
  defaultRecommendationMode: 'AUTO',
  recommendationsEnabled: false,
  relatedStringsType: 'ASSET',
};

function renderPage() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const page = render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>
        <AdminAiTranslateAutomationPage />
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return { ...page, queryClient };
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

describe('AdminAiTranslateAutomationPage', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    mocks.fetchAiTranslateAutomationConfig.mockResolvedValue(config);
    mocks.fetchAiTranslateAutomationRuns.mockResolvedValue([]);
    mocks.updateAiTranslateAutomationConfig.mockImplementation(
      (update: ApiAiTranslateAutomationConfigUpdate) => {
        const next = { ...config, ...update };
        mocks.fetchAiTranslateAutomationConfig.mockResolvedValue(next);
        return Promise.resolve(next);
      },
    );
  });

  it('saves locale exclusions with the existing automation settings and retains out-of-scope rules', async () => {
    mocks.fetchAiTranslateAutomationConfig.mockResolvedValue({
      ...config,
      translateType: 'TARGET_ONLY_DOCUMENT_V1',
      relatedStringsTypeByRepositoryId: { '1': 'ASSET' },
    });
    renderPage();
    expect(await screen.findByRole('link', { name: 'Repository settings' })).toHaveAttribute(
      'href',
      '/settings/system/repositories',
    );
    const repositoryButton = await screen.findByRole('button', {
      name: 'Edit locale exclusions for First repository',
    });
    await waitFor(() => expect(repositoryButton).toBeEnabled());
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Fallback translation prompt' })).toHaveTextContent(
      'Document context (v1)',
    );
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
      { ...automationSettings, excludedLocaleTagsByRepositoryId: { '2': ['ja'] } },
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
        ...automationSettings,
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
      { ...automationSettings, excludedLocaleTagsByRepositoryId: { '2': ['ja'] } },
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

  it('keeps the daily check draft through a refresh and a failed save, and can turn it off', async () => {
    const page = renderPage();
    const check = screen.getByRole('checkbox', {
      name: 'Check repository translation modes daily',
    });
    await waitFor(() => expect(check).toBeEnabled());
    expect(check).not.toBeChecked();
    expect(screen.getByRole('button', { name: 'Default repository mode' })).toHaveTextContent(
      'Auto',
    );
    expect(check).toHaveAccessibleDescription(/First-use checks also run when this is off/);
    fireEvent.click(check);
    fireEvent.click(screen.getByRole('button', { name: 'Hourly' }));
    act(() => {
      page.queryClient.setQueryData(['ai-translate-automation-config'], {
        ...config,
        sourceTextMaxCountPerLocale: 120,
      });
    });
    expect(check).toBeChecked();
    mocks.updateAiTranslateAutomationConfig.mockRejectedValueOnce(
      new Error('Could not save daily check'),
    );
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Could not save daily check');
    expect(check).toBeChecked();
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenLastCalledWith(
      {
        ...automationSettings,
        cronExpression: '0 0 * * * ?',
        sourceTextMaxCountPerLocale: 120,
        recommendationsEnabled: true,
      },
      expect.anything(),
    );
    page.unmount();
    renderPage();
    const saved = screen.getByRole('checkbox', {
      name: 'Check repository translation modes daily',
    });
    await waitFor(() => expect(saved).toBeChecked());
    fireEvent.click(saved);
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenLastCalledWith(
      expect.objectContaining({ recommendationsEnabled: false }),
      expect.anything(),
    );
  });

  it('hides the mode selector when the server lacks a configurable default', async () => {
    mocks.fetchAiTranslateAutomationConfig.mockResolvedValue({
      ...config,
      defaultRecommendationMode: undefined,
    });
    renderPage();
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Fallback translation prompt' })).toBeEnabled(),
    );
    expect(screen.queryByRole('button', { name: 'Default repository mode' })).toBeNull();
  });

  it('saves the global mode independently of daily checks and shows its meaning after reload', async () => {
    const page = renderPage();
    const mode = await screen.findByRole('button', { name: 'Default repository mode' });
    await waitFor(() => expect(mode).toBeEnabled());
    fireEvent.click(mode);
    fireEvent.click(
      within(screen.getByRole('menu')).getByRole('button', { name: /^Auto with a hint/ }),
    );
    expect(screen.getByRole('button', { name: 'Preferred translation prompt' })).toBeVisible();
    fireEvent.click(mode);
    fireEvent.click(within(screen.getByRole('menu')).getByRole('button', { name: /^Manual/ }));
    expect(screen.getByRole('button', { name: 'Related strings' })).toHaveTextContent('Same asset');
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenCalledWith(
      { ...automationSettings, defaultRecommendationMode: 'MANUAL' },
      expect.anything(),
    );
    page.unmount();
    renderPage();
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Default repository mode' })).toHaveTextContent(
        'Manual',
      ),
    );
    expect(
      screen.getByRole('checkbox', { name: 'Check repository translation modes daily' }),
    ).not.toBeChecked();
  });

  it('saves the document default and can switch future runs back to text units', async () => {
    const page = renderPage();
    const repositorySettingsKey = ['repository-translation-context', 1];
    page.queryClient.setQueryData(repositorySettingsKey, {
      effectiveTranslateType: 'TARGET_ONLY_NEW',
    });
    const mode = screen.getByRole('button', { name: 'Fallback translation prompt' });
    await waitFor(() => expect(mode).toBeEnabled());
    expect(mode).toHaveTextContent('Text units (v1)');
    expect(screen.getByText(/Translate individual strings, such as button labels/)).toBeVisible();
    fireEvent.click(mode);
    const options = within(screen.getByRole('menu'));
    expect(options.getByRole('button', { name: /^Text units \(v1\)/ })).toHaveTextContent(
      'using their descriptions and any related source strings.',
    );
    const documentOption = options.getByRole('button', { name: /^Document context \(v1\)/ });
    expect(documentOption).toHaveTextContent(
      'With Same asset, online runs can use surrounding text and existing translations',
    );
    fireEvent.click(documentOption);
    expect(screen.getByText(/Translate passages that read together/)).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenCalledWith(
      { ...automationSettings, translateType: 'TARGET_ONLY_DOCUMENT_V1' },
      expect.anything(),
    );
    const repositorySettings = await page.queryClient.fetchQuery({
      queryKey: repositorySettingsKey,
      queryFn: () => ({ effectiveTranslateType: 'TARGET_ONLY_DOCUMENT_V1' }),
      staleTime: 30_000,
    });
    expect(repositorySettings.effectiveTranslateType).toBe('TARGET_ONLY_DOCUMENT_V1');
    page.unmount();
    renderPage();
    const saved = screen.getByRole('button', { name: 'Fallback translation prompt' });
    await waitFor(() => expect(saved).toHaveTextContent('Document context (v1)'));
    fireEvent.click(saved);
    fireEvent.click(
      within(screen.getByRole('menu')).getByRole('button', { name: /^Text units \(v1\)/ }),
    );
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenLastCalledWith(
      { ...automationSettings, translateType: 'TARGET_ONLY_NEW' },
      expect.anything(),
    );
  });

  it('edits the inherited context independently of the saved document translation mode', async () => {
    const stored = { ...config, translateType: 'TARGET_ONLY_DOCUMENT_V1' };
    mocks.fetchAiTranslateAutomationConfig.mockResolvedValue(stored);
    const page = renderPage();
    const context = screen.getByRole('button', { name: 'Fallback related strings' });
    await waitFor(() => expect(context).toHaveTextContent('Same asset'));
    fireEvent.click(context);
    fireEvent.click(screen.getByRole('button', { name: /^No related strings/ }));
    const saved = { ...stored, relatedStringsType: 'NONE' };
    mocks.updateAiTranslateAutomationConfig.mockResolvedValue(saved);
    mocks.fetchAiTranslateAutomationConfig.mockResolvedValue(saved);
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await screen.findByText('Settings saved.');
    expect(mocks.updateAiTranslateAutomationConfig).toHaveBeenCalledWith(
      { ...automationSettings, relatedStringsType: 'NONE' },
      expect.anything(),
    );
    page.unmount();
    renderPage();
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Fallback related strings' })).toHaveTextContent(
        'No related strings',
      ),
    );
    expect(screen.getByRole('button', { name: 'Fallback translation prompt' })).toHaveTextContent(
      'Document context (v1)',
    );
  });
});
