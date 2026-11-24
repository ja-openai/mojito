import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import type * as ConfigurationHistoryApi from '../../api/configuration-history';
import { fetchConfigurationHistory } from '../../api/configuration-history';
import { fetchLocales } from '../../api/locales';
import { fetchRepositories } from '../../api/repositories';
import {
  applyGlobalTranslationLocales,
  fetchGlobalTranslationLocales,
  updateGlobalTranslationLocales,
} from '../../api/translation-locales';
import { AdminTranslationLocalesPage } from './AdminTranslationLocalesPage';

let currentRole = 'ROLE_ADMIN';

vi.mock('../../hooks/useUser', () => ({
  useUser: () => ({ role: currentRole }),
}));
vi.mock('../../api/translation-locales', () => ({
  applyGlobalTranslationLocales: vi.fn(),
  fetchGlobalTranslationLocales: vi.fn(),
  updateGlobalTranslationLocales: vi.fn(),
}));
vi.mock('../../api/locales', () => ({ fetchLocales: vi.fn() }));
vi.mock('../../api/repositories', () => ({ fetchRepositories: vi.fn() }));
vi.mock('../../api/configuration-history', async (importOriginal) => ({
  ...(await importOriginal<typeof ConfigurationHistoryApi>()),
  fetchConfigurationHistory: vi.fn(),
}));

function renderPage() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  const view = render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={['/settings/system/translation-locales']}>
        <Routes>
          <Route
            path="/settings/system/translation-locales"
            element={<AdminTranslationLocalesPage />}
          />
          <Route path="/settings/me" element={<h1>My settings destination</h1>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return { ...view, queryClient };
}

const saveButton = () => screen.getByRole('button', { name: 'Save changes' });
const localeButton = () => screen.getByRole('button', { name: 'Translation locales' });
const french = () => screen.getByRole('checkbox', { name: /^French\s*fr\b/ });
const japanese = () => screen.getByRole('checkbox', { name: /^Japanese\s*ja\b/ });
const english = () => screen.getByRole('checkbox', { name: /^English\s*en\b/ });
const repositoryButton = () => screen.getByRole('button', { name: 'Repositories' });
const applyButton = () => screen.getByRole('button', { name: 'Apply saved global locales' });

async function chooseRepository(name = 'Website') {
  await waitFor(() => expect(repositoryButton()).toBeEnabled());
  await userEvent.click(repositoryButton());
  await userEvent.click(screen.getByRole('checkbox', { name: new RegExp(`^${name}\\b`) }));
  await userEvent.click(repositoryButton());
}

async function waitForLoaded() {
  await waitFor(() => expect(localeButton()).toBeEnabled());
}

async function clearLocales() {
  await userEvent.click(localeButton());
  await userEvent.click(screen.getByRole('button', { name: 'Clear' }));
  await userEvent.click(localeButton());
}

describe('AdminTranslationLocalesPage', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    currentRole = 'ROLE_ADMIN';
    vi.mocked(fetchConfigurationHistory).mockResolvedValue({ items: [], nextBeforeId: null });
    vi.mocked(fetchGlobalTranslationLocales).mockResolvedValue(['fr']);
    vi.mocked(fetchLocales).mockResolvedValue([
      { bcp47Tag: 'en' },
      { bcp47Tag: 'fr' },
      { bcp47Tag: 'ja' },
    ]);
    vi.mocked(updateGlobalTranslationLocales).mockImplementation((tags) => Promise.resolve(tags));
    vi.mocked(fetchRepositories).mockResolvedValue([
      { id: 7, name: 'Website' },
      { id: 8, name: 'Email' },
      { id: 9, name: 'Managed glossary', isGlossary: true },
    ]);
    vi.mocked(applyGlobalTranslationLocales).mockImplementation((repositoryIds) =>
      Promise.resolve({ repositoryIds, globalLocaleTags: ['fr'] }),
    );
  });

  it('previews and restores an older global list into the draft before saving', async () => {
    vi.mocked(fetchConfigurationHistory).mockResolvedValue({
      items: [
        {
          id: 12,
          createdDate: '2026-01-10T12:00:00Z',
          createdBy: 'admin@example.com',
          action: 'GLOBAL_LOCALES_UPDATED',
          before: { targetLocaleTags: ['ja'] },
          after: { targetLocaleTags: ['fr'] },
        },
      ],
      nextBeforeId: null,
    });
    renderPage();
    await waitForLoaded();
    expect(fetchConfigurationHistory).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole('button', { name: 'View history' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Restore previous values' }));
    expect(screen.getByRole('dialog')).toHaveTextContent('ja');
    await userEvent.click(screen.getByRole('button', { name: 'Use these values' }));
    expect(updateGlobalTranslationLocales).not.toHaveBeenCalled();
    expect(applyGlobalTranslationLocales).not.toHaveBeenCalled();
    expect(saveButton()).toBeEnabled();
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    const calls = vi.mocked(updateGlobalTranslationLocales).mock.calls;
    expect(calls[calls.length - 1]?.[0]).toEqual(['ja']);
  });

  it('loads saved locale selections and saves additions and removals explicitly', async () => {
    const user = userEvent.setup();
    const { queryClient } = renderPage();
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries');
    await waitForLoaded();

    expect(screen.getByRole('heading', { name: 'Global translation locales' })).toBeInTheDocument();
    expect(saveButton()).toBeDisabled();
    expect(screen.getByRole('contentinfo', { name: 'Settings actions' })).toContainElement(
      saveButton(),
    );
    expect(screen.getAllByRole('button', { name: 'Save changes' })).toHaveLength(1);
    await user.click(localeButton());
    expect(french()).toBeChecked();
    expect(japanese()).not.toBeChecked();
    await user.click(french());
    await user.click(japanese());
    await user.click(localeButton());
    expect(updateGlobalTranslationLocales).not.toHaveBeenCalled();
    await user.click(saveButton());

    await waitFor(() => expect(updateGlobalTranslationLocales).toHaveBeenCalled());
    expect(vi.mocked(updateGlobalTranslationLocales).mock.calls[0][0]).toEqual(['ja']);
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['repository-target-locales'] });
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['repositories'] });
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['configuration-history'] });
    await waitFor(() => expect(saveButton()).toBeDisabled());
    await user.click(localeButton());
    expect(japanese()).toBeChecked();
    expect(french()).not.toBeChecked();
  });

  it('clears the global list only when the empty draft is saved', async () => {
    const user = userEvent.setup();
    vi.mocked(fetchGlobalTranslationLocales).mockResolvedValue(['fr', 'ja']);
    renderPage();
    await waitForLoaded();

    await clearLocales();
    expect(updateGlobalTranslationLocales).not.toHaveBeenCalled();
    expect(saveButton()).toBeEnabled();
    await user.click(saveButton());

    await waitFor(() => expect(updateGlobalTranslationLocales).toHaveBeenCalled());
    expect(vi.mocked(updateGlobalTranslationLocales).mock.calls[0][0]).toEqual([]);
    await waitFor(() => expect(saveButton()).toBeDisabled());
    await user.click(localeButton());
    expect(french()).not.toBeChecked();
    expect(japanese()).not.toBeChecked();
  });

  it('resets an unsaved draft to the saved list without sending an update', async () => {
    const user = userEvent.setup();
    renderPage();
    await waitForLoaded();
    await clearLocales();
    await user.click(screen.getByRole('button', { name: 'Discard changes' }));

    expect(saveButton()).toBeDisabled();
    expect(updateGlobalTranslationLocales).not.toHaveBeenCalled();
    await user.click(localeButton());
    expect(french()).toBeChecked();
  });

  it('prevents saving when the saved list fails to load and allows retrying', async () => {
    const user = userEvent.setup();
    vi.mocked(fetchGlobalTranslationLocales).mockRejectedValueOnce(new Error('Offline'));
    renderPage();

    await screen.findByRole('button', { name: 'Retry' });
    const save = screen.queryByRole('button', { name: 'Save changes' });
    if (save) expect(save).toBeDisabled();
    expect(updateGlobalTranslationLocales).not.toHaveBeenCalled();
    vi.mocked(fetchGlobalTranslationLocales).mockResolvedValue(['ja']);
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    await waitForLoaded();
    await user.click(localeButton());
    expect(japanese()).toBeChecked();
    expect(french()).not.toBeChecked();
    expect(updateGlobalTranslationLocales).not.toHaveBeenCalled();
  });

  it('retains the draft after a failed save and retries the same locale list', async () => {
    const user = userEvent.setup();
    vi.mocked(updateGlobalTranslationLocales).mockRejectedValueOnce(new Error('Offline'));
    renderPage();
    await waitForLoaded();
    await user.click(localeButton());
    await user.click(japanese());
    await user.click(localeButton());
    await user.click(saveButton());
    expect(await screen.findByRole('alert')).toHaveTextContent('Offline');

    expect(saveButton()).toBeEnabled();
    await user.click(localeButton());
    expect(french()).toBeChecked();
    expect(japanese()).toBeChecked();
    await user.click(localeButton());
    await user.click(saveButton());
    await waitFor(() => expect(saveButton()).toBeDisabled());
    expect(vi.mocked(updateGlobalTranslationLocales).mock.calls.map(([tags]) => tags)).toEqual([
      ['fr', 'ja'],
      ['fr', 'ja'],
    ]);
  });

  it('preserves unsaved locale choices when the saved list refreshes in the background', async () => {
    const user = userEvent.setup();
    const { queryClient } = renderPage();
    await waitForLoaded();
    await user.click(localeButton());
    await user.click(japanese());

    act(() => {
      queryClient.setQueryData(['global-translation-locales'], ['en']);
    });

    expect(french()).toBeChecked();
    expect(japanese()).toBeChecked();
    expect(english()).not.toBeChecked();
    await user.click(localeButton());
    await user.click(saveButton());
    await waitFor(() => expect(updateGlobalTranslationLocales).toHaveBeenCalled());
    expect(vi.mocked(updateGlobalTranslationLocales).mock.calls[0][0]).toEqual(['fr', 'ja']);
  });

  it('applies to selected repositories and reflects the saved list returned by the server', async () => {
    vi.mocked(applyGlobalTranslationLocales).mockResolvedValue({
      repositoryIds: [7],
      globalLocaleTags: ['ja'],
    });
    const { queryClient } = renderPage();
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries');
    await waitForLoaded();
    expect(applyButton()).toBeDisabled();
    await chooseRepository();
    expect(screen.getByText(/1 repository selected/)).toHaveTextContent(
      'Any locale overrides on these repositories will be removed.',
    );
    await userEvent.click(applyButton());

    expect(
      await screen.findByText(/Applied the saved global list to 1 repository/),
    ).toHaveTextContent('Selected repositories now inherit global translation locales.');
    expect(vi.mocked(applyGlobalTranslationLocales).mock.calls.map(([ids]) => ids)).toEqual([[7]]);
    expect(updateGlobalTranslationLocales).not.toHaveBeenCalled();
    expect(queryClient.getQueryData(['global-translation-locales'])).toEqual(['ja']);
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['repository-target-locales'] });
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['repositories'] });
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['configuration-history'] });
    expect(
      screen.getByRole('group', { name: 'Saved global translation locales' }),
    ).toHaveTextContent('ja');
    expect(screen.getByText(/0 repositories selected/)).toBeInTheDocument();
    expect(applyButton()).toBeDisabled();
    await userEvent.click(localeButton());
    expect(japanese()).toBeChecked();
    expect(french()).not.toBeChecked();
  });

  it('selects all available normal repositories explicitly and can clear the selection', async () => {
    renderPage();
    await waitForLoaded();
    await waitFor(() => expect(repositoryButton()).toBeEnabled());
    await userEvent.click(repositoryButton());
    expect(screen.queryByRole('checkbox', { name: /^Managed glossary\b/ })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Select all' }));
    expect(screen.getByText(/2 repositories selected/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Clear' }));
    expect(applyButton()).toBeDisabled();
    expect(applyGlobalTranslationLocales).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole('button', { name: 'Select all' }));
    await userEvent.click(repositoryButton());
    await userEvent.click(applyButton());
    await waitFor(() =>
      expect(vi.mocked(applyGlobalTranslationLocales).mock.calls.map(([ids]) => ids)).toEqual([
        [7, 8],
      ]),
    );
  });

  it('keeps the selection after an apply error and retries only those repositories', async () => {
    vi.mocked(applyGlobalTranslationLocales).mockRejectedValueOnce(
      new Error('Repository update rejected'),
    );
    renderPage();
    await waitForLoaded();
    await chooseRepository('Email');
    await userEvent.click(applyButton());
    expect(await screen.findByRole('alert')).toHaveTextContent('Repository update rejected');
    expect(applyButton()).toBeEnabled();
    expect(screen.getByText(/1 repository selected/)).toBeInTheDocument();
    await userEvent.click(applyButton());
    await screen.findByText(/Applied the saved global list to 1 repository/);
    expect(vi.mocked(applyGlobalTranslationLocales).mock.calls.map(([ids]) => ids)).toEqual([
      [8],
      [8],
    ]);
  });

  it('requires saving or resetting a global draft before applying', async () => {
    renderPage();
    await waitForLoaded();
    await chooseRepository();
    await clearLocales();
    expect(applyButton()).toBeDisabled();
    expect(
      screen.getByText('Save or discard the global locale draft before applying.'),
    ).toBeInTheDocument();
    expect(
      screen.getByRole('group', { name: 'Saved global translation locales' }),
    ).toHaveTextContent('fr');
    await userEvent.click(applyButton());
    expect(applyGlobalTranslationLocales).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole('button', { name: 'Discard changes' }));
    expect(applyButton()).toBeEnabled();
    await userEvent.click(localeButton());
    await userEvent.click(japanese());
    await userEvent.click(localeButton());
    expect(applyButton()).toBeDisabled();
    await userEvent.click(saveButton());
    await waitFor(() => expect(applyButton()).toBeEnabled());
    expect(
      screen.getByRole('group', { name: 'Saved global translation locales' }),
    ).toHaveTextContent('fr, ja');
    expect(applyGlobalTranslationLocales).not.toHaveBeenCalled();
  });

  it('allows applying an empty saved list and explains that no targets will remain', async () => {
    vi.mocked(fetchGlobalTranslationLocales).mockResolvedValue([]);
    vi.mocked(applyGlobalTranslationLocales).mockResolvedValue({
      repositoryIds: [7],
      globalLocaleTags: [],
    });
    renderPage();
    await waitForLoaded();
    expect(
      screen.getByRole('group', { name: 'Saved global translation locales' }),
    ).toHaveTextContent('None — selected repositories will have no target locales.');
    await chooseRepository();
    expect(applyButton()).toBeEnabled();
    await userEvent.click(applyButton());
    await screen.findByText(/Applied the saved global list to 1 repository/);
    expect(vi.mocked(applyGlobalTranslationLocales).mock.calls.map(([ids]) => ids)).toEqual([[7]]);
  });

  it('disables global editing and repeat application while a bulk request is pending', async () => {
    let finishApply!: (result: { repositoryIds: number[]; globalLocaleTags: string[] }) => void;
    vi.mocked(applyGlobalTranslationLocales).mockImplementation(
      () =>
        new Promise((resolve) => {
          finishApply = resolve;
        }),
    );
    renderPage();
    await waitForLoaded();
    await chooseRepository();
    await userEvent.click(applyButton());
    expect(screen.getByRole('button', { name: 'Applying…' })).toBeDisabled();
    expect(localeButton()).toBeDisabled();
    expect(saveButton()).toBeDisabled();
    expect(repositoryButton()).toBeDisabled();
    act(() => {
      finishApply({ repositoryIds: [7], globalLocaleTags: ['fr'] });
    });
    await waitFor(() => expect(localeButton()).toBeEnabled());
    expect(applyGlobalTranslationLocales).toHaveBeenCalledTimes(1);
  });

  it('prevents application during a global save', async () => {
    let finishSave!: (tags: string[]) => void;
    vi.mocked(updateGlobalTranslationLocales).mockImplementation(
      () =>
        new Promise((resolve) => {
          finishSave = resolve;
        }),
    );
    renderPage();
    await waitForLoaded();
    await chooseRepository();
    await clearLocales();
    await userEvent.click(saveButton());
    expect(applyButton()).toBeDisabled();
    expect(repositoryButton()).toBeDisabled();
    act(() => {
      finishSave([]);
    });
    await waitFor(() => expect(applyButton()).toBeEnabled());
  });

  it('removes stale repository selections after the available repositories refresh', async () => {
    const { queryClient } = renderPage();
    await waitForLoaded();
    await chooseRepository();
    act(() => {
      queryClient.setQueryData(['repositories'], [{ id: 8, name: 'Email' }]);
    });
    await waitFor(() => expect(applyButton()).toBeDisabled());
    expect(screen.getByText(/0 repositories selected/)).toBeInTheDocument();
    await userEvent.click(repositoryButton());
    await userEvent.click(screen.getByRole('button', { name: 'Select all' }));
    await userEvent.click(repositoryButton());
    await userEvent.click(applyButton());
    await waitFor(() =>
      expect(vi.mocked(applyGlobalTranslationLocales).mock.calls.map(([ids]) => ids)).toEqual([
        [8],
      ]),
    );
  });

  it('disables bulk actions after a repository load failure and allows retrying', async () => {
    vi.mocked(fetchRepositories).mockRejectedValueOnce(new Error('Repositories unavailable'));
    renderPage();
    await waitForLoaded();
    expect(await screen.findByRole('alert')).toHaveTextContent('Repositories unavailable');
    expect(repositoryButton()).toBeDisabled();
    expect(applyButton()).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: 'Retry repositories' }));
    await chooseRepository();
    expect(applyButton()).toBeEnabled();
  });

  it.each(['ROLE_PM', 'ROLE_TRANSLATOR', 'ROLE_USER'])(
    'redirects %s without fetching global settings or the locale catalog',
    async (role) => {
      currentRole = role;
      renderPage();

      await screen.findByRole('heading', { name: 'My settings destination' });
      expect(fetchGlobalTranslationLocales).not.toHaveBeenCalled();
      expect(fetchLocales).not.toHaveBeenCalled();
      expect(fetchRepositories).not.toHaveBeenCalled();
      expect(applyGlobalTranslationLocales).not.toHaveBeenCalled();
      expect(updateGlobalTranslationLocales).not.toHaveBeenCalled();
    },
  );
});
