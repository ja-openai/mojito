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
const applyButton = () => screen.getByRole('button', { name: 'Apply to repositories…' });
const confirmApply = () => screen.getByRole('button', { name: 'Apply to selected repositories' });
const repositoryCheckbox = (name: string) => screen.getByRole('checkbox', { name });
const localeButton = () => screen.getByRole('button', { name: 'Translation locales' });
const french = () => screen.getByRole('checkbox', { name: /^French\s*fr\b/ });
const japanese = () => screen.getByRole('checkbox', { name: /^Japanese\s*ja\b/ });

function repositoryLocale(bcp47Tag: string, parentTag: string, toBeFullyTranslated = true) {
  return {
    locale: { bcp47Tag },
    parentLocale: { locale: { bcp47Tag: parentTag } },
    toBeFullyTranslated,
  };
}

async function waitForLoaded() {
  await waitFor(() => expect(localeButton()).toBeEnabled());
}

describe('AdminTranslationLocalesPage', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    currentRole = 'ROLE_ADMIN';
    vi.mocked(fetchRepositories).mockResolvedValue([
      {
        id: 7,
        name: 'Website',
        sourceLocale: { bcp47Tag: 'en' },
        repositoryLocales: [repositoryLocale('ja', 'en')],
      },
      {
        id: 8,
        name: 'Mobile',
        sourceLocale: { bcp47Tag: 'fr' },
        repositoryLocales: [repositoryLocale('de', 'fr')],
      },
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
    const user = userEvent.setup();
    vi.mocked(fetchGlobalTranslationLocales).mockResolvedValue(['en', 'fr']);
    vi.spyOn(history, 'fetchConfigurationHistory').mockResolvedValue({
      items: [],
      nextBeforeId: null,
    });
    const { queryClient } = renderPage();
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries');
    vi.mocked(applyGlobalTranslationLocales).mockResolvedValue({
      repositoryIds: [7],
      globalLocaleTags: ['en', 'fr'],
    });
    await waitForLoaded();
    await user.click(localeButton());
    await user.click(screen.getByRole('button', { name: 'Clear' }));
    await user.click(localeButton());
    expect(applyButton()).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Discard changes' }));
    await user.click(applyButton());
    expect(
      await screen.findByRole('dialog', { name: 'Apply global translation locales' }),
    ).toBeVisible();
    expect(confirmApply()).toBeDisabled();
    expect(screen.queryByRole('checkbox', { name: 'Glossary' })).not.toBeInTheDocument();
    const website = screen.getByRole('group', { name: 'Changes for Website' });
    const mobile = screen.getByRole('group', { name: 'Changes for Mobile' });
    expect(website).toHaveTextContent('Add: fr');
    expect(website).toHaveTextContent('Remove: ja');
    expect(mobile).toHaveTextContent('Add: en');
    expect(mobile).toHaveTextContent('Remove: de');
    const search = screen.getByRole('searchbox', { name: 'Find repositories' });
    await user.type(search, 'Web');
    expect(screen.queryByRole('checkbox', { name: 'Mobile' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Select all matching repositories' }));
    await user.clear(search);
    expect(repositoryCheckbox('Website')).toBeChecked();
    expect(repositoryCheckbox('Mobile')).not.toBeChecked();
    await user.type(search, 'Mob');
    await user.click(screen.getByRole('button', { name: 'Select all matching repositories' }));
    await user.clear(search);
    expect(repositoryCheckbox('Website')).toBeChecked();
    expect(repositoryCheckbox('Mobile')).toBeChecked();
    await user.click(repositoryCheckbox('Mobile'));
    expect(screen.getByRole('group', { name: 'Changes for Mobile' })).toHaveTextContent(
      'Remove: de',
    );
    expect(applyGlobalTranslationLocales).not.toHaveBeenCalled();
    await user.click(confirmApply());
    expect(
      await screen.findByText('1 repository now uses the global locale list.'),
    ).toBeInTheDocument();
    expect(vi.mocked(applyGlobalTranslationLocales).mock.calls.map(([ids]) => ids)).toEqual([[7]]);
    expect(updateGlobalTranslationLocales).not.toHaveBeenCalled();
    expect(queryClient.getQueryData(['global-translation-locales'])).toEqual(['en', 'fr']);
    expect(invalidate).toHaveBeenCalledWith({ queryKey: history.configurationHistoryQueryKey(7) });
    expect(invalidate).not.toHaveBeenCalledWith({
      queryKey: history.configurationHistoryQueryKey(8),
    });
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await waitFor(() => expect(applyButton()).toHaveFocus());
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

  it('blocks a retained child losing its parent and allows a matching repository to adopt the list', async () => {
    vi.mocked(fetchGlobalTranslationLocales).mockResolvedValue(['fr-CA']);
    vi.mocked(fetchRepositories).mockResolvedValue([
      {
        id: 7,
        name: 'Website',
        sourceLocale: { bcp47Tag: 'en' },
        repositoryLocales: [repositoryLocale('fr', 'en'), repositoryLocale('fr-CA', 'fr')],
      },
      {
        id: 8,
        name: 'Mobile',
        sourceLocale: { bcp47Tag: 'en' },
        repositoryLocales: [repositoryLocale('fr-CA', 'en', false)],
      },
    ]);
    const user = userEvent.setup();
    renderPage();
    await waitForLoaded();
    await user.click(applyButton());
    await user.click(repositoryCheckbox('Mobile'));
    expect(screen.getByRole('group', { name: 'Changes for Mobile' })).toHaveTextContent(
      'No locale changes',
    );
    expect(confirmApply()).toBeEnabled();
    await user.click(repositoryCheckbox('Website'));
    expect(screen.getByRole('group', { name: 'Changes for Website' })).toHaveTextContent(
      'Keep fr in the global list or remove fr-CA',
    );
    expect(confirmApply()).toBeDisabled();
    await user.click(repositoryCheckbox('Website'));
    expect(confirmApply()).toBeEnabled();
    expect(applyGlobalTranslationLocales).not.toHaveBeenCalled();
  });

  it('discards the repository selection on Escape or Cancel without making a change', async () => {
    const user = userEvent.setup();
    renderPage();
    await waitForLoaded();
    await user.click(applyButton());
    await user.click(repositoryCheckbox('Website'));
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await waitFor(() => expect(applyButton()).toHaveFocus());
    await user.keyboard('{Enter}');
    expect(repositoryCheckbox('Website')).not.toBeChecked();
    expect(confirmApply()).toBeDisabled();
    await user.click(repositoryCheckbox('Mobile'));
    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(applyGlobalTranslationLocales).not.toHaveBeenCalled();
    expect(updateGlobalTranslationLocales).not.toHaveBeenCalled();
  });

  it('retries an empty saved list on the same selection after a failure', async () => {
    vi.mocked(fetchGlobalTranslationLocales).mockResolvedValue([]);
    vi.mocked(applyGlobalTranslationLocales)
      .mockRejectedValueOnce(new Error('Cannot remove a required parent locale'))
      .mockResolvedValue({ repositoryIds: [8, 7], globalLocaleTags: [] });
    renderPage();
    await waitForLoaded();
    await userEvent.click(applyButton());
    expect(
      screen.getByRole('group', { name: 'Saved global translation locales' }),
    ).toHaveTextContent(/empty/i);
    await userEvent.click(repositoryCheckbox('Website'));
    await userEvent.click(repositoryCheckbox('Mobile'));
    await userEvent.click(confirmApply());
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Cannot remove a required parent locale',
    );
    expect(repositoryCheckbox('Website')).toBeChecked();
    expect(repositoryCheckbox('Mobile')).toBeChecked();
    await userEvent.click(confirmApply());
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
