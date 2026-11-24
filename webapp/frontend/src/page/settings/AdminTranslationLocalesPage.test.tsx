import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import * as history from '../../api/configuration-history';
import { fetchLocales } from '../../api/locales';
import {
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
  updateGlobalTranslationLocales: vi.fn(),
}));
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

  it.each(['ROLE_PM', 'ROLE_TRANSLATOR', 'ROLE_USER'])(
    'redirects %s without fetching global settings or the locale catalog',
    async (role) => {
      currentRole = role;
      renderPage();

      await screen.findByRole('heading', { name: 'My settings destination' });
      expect(fetchGlobalTranslationLocales).not.toHaveBeenCalled();
      expect(fetchLocales).not.toHaveBeenCalled();
      expect(updateGlobalTranslationLocales).not.toHaveBeenCalled();
    },
  );
});
