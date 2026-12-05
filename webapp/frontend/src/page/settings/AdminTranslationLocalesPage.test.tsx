import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import * as history from '../../api/configuration-history';
import { fetchLocales } from '../../api/locales';
import { fetchRepositories } from '../../api/repositories';
import {
  applyGlobalTranslationLocales,
  fetchGlobalTranslationLocales,
  updateGlobalTranslationLocales,
} from '../../api/translation-locales';
import { AdminGlobalLocaleSettingsPage } from './AdminGlobalLocaleSettingsPage';

let currentRole = 'ROLE_ADMIN';

vi.mock('../../hooks/useUser', () => ({
  useUser: () => ({ role: currentRole }),
}));
vi.mock('../../api/translation-locales', () => ({
  fetchGlobalTranslationLocales: vi.fn(),
  applyGlobalTranslationLocales: vi.fn(),
  updateGlobalTranslationLocales: vi.fn(),
}));
vi.mock('../../api/repositories', () => ({ fetchRepositories: vi.fn() }));
vi.mock('../../api/locales', () => ({ fetchLocales: vi.fn() }));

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
            element={<AdminGlobalLocaleSettingsPage setting="translation" />}
          />
          <Route path="/settings/me" element={<h1>My settings destination</h1>} />
          <Route path="/settings/system/repositories" element={<h1>Repository settings</h1>} />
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

async function waitForLoaded() {
  await waitFor(() => expect(localeButton()).toBeEnabled());
}

describe('AdminTranslationLocalesPage', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    currentRole = 'ROLE_ADMIN';
    vi.mocked(fetchRepositories).mockResolvedValue([
      { id: 7, name: 'Website' },
      { id: 8, name: 'Mobile' },
      { id: 9, name: 'Glossary', isGlossary: true },
    ]);
    vi.mocked(fetchGlobalTranslationLocales).mockResolvedValue(['fr']);
    vi.mocked(fetchLocales).mockResolvedValue([
      { bcp47Tag: 'en' },
      { bcp47Tag: 'fr' },
      { bcp47Tag: 'ja' },
    ]);
    vi.mocked(updateGlobalTranslationLocales).mockImplementation((tags) => Promise.resolve(tags));
  });

  it('restores an empty global list to the draft and saves it on confirmation', async () => {
    vi.spyOn(history, 'fetchConfigurationHistory').mockResolvedValue({
      items: [
        {
          id: 1,
          createdDate: '2026-01-10T12:00:00Z',
          before: { targetLocaleTags: [] },
          after: { targetLocaleTags: ['fr'] },
        },
      ],
      nextBeforeId: null,
    });
    renderPage();
    await waitForLoaded();
    await userEvent.click(screen.getByRole('button', { name: 'View history' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Restore previous values' }));
    expect(screen.getByRole('table', { name: 'Restore preview' })).toHaveTextContent('None');
    await userEvent.click(screen.getByRole('button', { name: 'Use these values' }));
    expect(updateGlobalTranslationLocales).not.toHaveBeenCalled();
    await userEvent.click(saveButton());
    await waitFor(() => expect(updateGlobalTranslationLocales).toHaveBeenCalled());
    expect(vi.mocked(updateGlobalTranslationLocales).mock.calls[0][0]).toEqual([]);
  });

  it('loads saved locale selections and saves additions and removals explicitly', async () => {
    const user = userEvent.setup();
    const { queryClient } = renderPage();
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries');
    await waitForLoaded();

    expect(screen.getByRole('heading', { name: 'Global translation locales' })).toBeInTheDocument();
    expect(saveButton()).toBeDisabled();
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
    await waitFor(() => expect(saveButton()).toBeDisabled());
    await user.click(localeButton());
    expect(japanese()).toBeChecked();
    expect(french()).not.toBeChecked();
  });

  it('switches only the selected repositories to the saved list and refreshes their history', async () => {
    vi.spyOn(history, 'fetchConfigurationHistory').mockResolvedValue({
      items: [],
      nextBeforeId: null,
    });
    const { queryClient } = renderPage();
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries');
    vi.mocked(applyGlobalTranslationLocales).mockResolvedValue({
      repositoryIds: [7],
      globalLocaleTags: ['ja'],
    });
    await waitForLoaded();
    const apply = screen.getByRole('button', { name: 'Apply saved global locales' });
    const repositories = screen.getByRole('button', { name: 'Repositories' });
    expect(apply).toBeDisabled();
    await userEvent.click(repositories);
    expect(screen.queryByRole('checkbox', { name: /Glossary/ })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('checkbox', { name: /Website/ }));
    await userEvent.click(repositories);
    await userEvent.click(screen.getByRole('button', { name: 'Clear selection' }));
    expect(apply).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: 'Discard changes' }));
    await userEvent.click(apply);
    expect(
      await screen.findByText('1 repository now uses the global locale list.'),
    ).toBeInTheDocument();
    expect(vi.mocked(applyGlobalTranslationLocales).mock.calls.map(([ids]) => ids)).toEqual([[7]]);
    expect(updateGlobalTranslationLocales).not.toHaveBeenCalled();
    expect(queryClient.getQueryData(['global-translation-locales'])).toEqual(['ja']);
    expect(invalidate).toHaveBeenCalledWith({ queryKey: history.configurationHistoryQueryKey(7) });
    expect(apply).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: 'View history' }));
    const link = await screen.findByRole('link', { name: 'Repository settings' });
    expect(screen.getByRole('dialog')).toHaveTextContent(
      'No changes to the global translation locale list yet. Applying the list to a repository is recorded in that repository’s history.',
    );
    await userEvent.tab();
    expect(link).toHaveFocus();
    await userEvent.click(link);
    expect(screen.getByRole('heading', { name: 'Repository settings' })).toBeInTheDocument();
  });

  it('retries an empty saved list on the same selection after a failure', async () => {
    vi.mocked(fetchGlobalTranslationLocales).mockResolvedValue([]);
    vi.mocked(applyGlobalTranslationLocales)
      .mockRejectedValueOnce(new Error('Cannot remove a required parent locale'))
      .mockResolvedValue({ repositoryIds: [8, 7], globalLocaleTags: [] });
    renderPage();
    await waitForLoaded();
    expect(
      screen.getByText(/selected repositories will have no target locales/i),
    ).toBeInTheDocument();
    const repositories = screen.getByRole('button', { name: 'Repositories' });
    await userEvent.click(repositories);
    await userEvent.click(screen.getByRole('button', { name: 'Select all' }));
    await userEvent.click(repositories);
    const apply = screen.getByRole('button', { name: 'Apply saved global locales' });
    await userEvent.click(apply);
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Cannot remove a required parent locale',
    );
    await userEvent.click(apply);
    await screen.findByText('2 repositories now use the global locale list.');
    const submitted = vi
      .mocked(applyGlobalTranslationLocales)
      .mock.calls.map(([ids]) => [...ids].sort());
    expect(submitted).toEqual([
      [7, 8],
      [7, 8],
    ]);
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
      expect(updateGlobalTranslationLocales).not.toHaveBeenCalled();
    },
  );
});
