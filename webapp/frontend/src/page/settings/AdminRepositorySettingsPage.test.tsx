import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type * as ConfigurationHistoryApi from '../../api/configuration-history';
import { fetchConfigurationHistory } from '../../api/configuration-history';
import { fetchRepositoryGenerationExclusions } from '../../api/generation-settings';
import type * as IntegrityConfigurationsApi from '../../api/integrity-checker-configurations';
import {
  fetchIntegrityCheckerConfigurations,
  fetchRepositoryIntegrityCheckers,
} from '../../api/integrity-checker-configurations';
import { fetchLocales } from '../../api/locales';
import { fetchRepositories } from '../../api/repositories';
import {
  fetchRepositoryTargetLocales,
  fetchRepositoryTranslationContext,
  type RepositorySettings,
  type RepositorySettingsUpdate,
  type RepositoryTargetLocales,
  type RepositoryTranslationContext,
  updateRepositorySettings,
} from '../../api/repository-settings';
import { AdminRepositorySettingsPage } from './AdminRepositorySettingsPage';

let currentRole = 'ROLE_ADMIN';
vi.mock('../../hooks/useUser', () => ({ useUser: () => ({ role: currentRole }) }));
vi.mock('../../api/locales', () => ({ fetchLocales: vi.fn() }));
vi.mock('../../api/repositories', () => ({ fetchRepositories: vi.fn() }));
vi.mock('../../api/repository-settings', () => ({
  fetchRepositoryTargetLocales: vi.fn(),
  fetchRepositoryTranslationContext: vi.fn(),
  updateRepositorySettings: vi.fn(),
}));
vi.mock('../../api/generation-settings', () => ({ fetchRepositoryGenerationExclusions: vi.fn() }));
vi.mock('../../api/integrity-checker-configurations', async (importOriginal) => ({
  ...(await importOriginal<typeof IntegrityConfigurationsApi>()),
  fetchIntegrityCheckerConfigurations: vi.fn(),
  fetchRepositoryIntegrityCheckers: vi.fn(),
}));
vi.mock('../../api/configuration-history', async (importOriginal) => ({
  ...(await importOriginal<typeof ConfigurationHistoryApi>()),
  fetchConfigurationHistory: vi.fn(),
}));

const defaultContext: RepositoryTranslationContext = {
  overrideMode: null,
  fallbackMode: 'USAGES',
  fallbackSource: 'DEFAULT',
  effectiveMode: 'USAGES',
  effectiveSource: 'DEFAULT',
};
function targetSettings(
  targetLocaleTags: string[],
  overrideLocaleTags: string[] | null = targetLocaleTags,
  globalLocaleTags = ['en', 'fr', 'ja'],
): RepositoryTargetLocales {
  return { sourceLocaleTag: 'en', targetLocaleTags, overrideLocaleTags, globalLocaleTags };
}
function generationSettings(
  overrideLocaleTags: string[] | null = ['fr'],
  globalLocaleTags = ['en', 'ja'],
) {
  return {
    globalLocaleTags,
    overrideLocaleTags,
    effectiveLocaleTags: overrideLocaleTags ?? globalLocaleTags,
  };
}
function savedSettings(update: RepositorySettingsUpdate): RepositorySettings {
  return {
    targetLocales: targetSettings(update.targetLocaleTags ?? ['fr', 'ja'], update.targetLocaleTags),
    translationContext: {
      ...defaultContext,
      overrideMode: update.contextMode,
      effectiveMode: update.contextMode ?? 'USAGES',
      effectiveSource: update.contextMode === null ? 'DEFAULT' : 'REPOSITORY',
    },
    generationExclusions: generationSettings(update.generationExcludedLocaleTags),
    integrityCheckers: {
      configurationId: update.integrityCheckers?.configurationId ?? null,
      configurationName: update.integrityCheckers?.configurationId ? 'formatjs-monorepo' : null,
      localRules: [],
      effectiveRules: [],
    },
  };
}
const defaultUpdate = {
  targetLocaleTags: ['fr', 'fr-CA'],
  contextMode: null,
  generationExcludedLocaleTags: ['fr'],
  integrityCheckers: { configurationId: null },
};
const repositoryButton = () => screen.getByRole('button', { name: 'Repository' });
const localeButton = () => screen.getByRole('button', { name: 'Target locales' });
const localeModeButton = () => screen.getByRole('button', { name: 'Translation locale mode' });
const contextButton = () => screen.getByRole('button', { name: 'Translation context' });
const generationModeButton = () =>
  screen.getByRole('button', { name: 'Generation exclusion mode' });
const exclusionsButton = () =>
  screen.getByRole('button', { name: 'Repository generation exclusions' });
const saveButton = () => screen.getByRole('button', { name: 'Save changes' });
const discardButton = () => screen.getByRole('button', { name: 'Discard changes' });
const french = () => screen.getByRole('checkbox', { name: /^French\s*fr\b/ });
const canadianFrench = () => screen.getByRole('checkbox', { name: /^French \(Canada\)\s*fr-CA\b/ });
const japanese = () => screen.getByRole('checkbox', { name: /^Japanese\s*ja\b/ });

function renderPage() {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={['/settings/system/repositories']}>
        <Routes>
          <Route path="/settings/system/repositories" element={<AdminRepositorySettingsPage />} />
          <Route path="/settings/me" element={<h1>My settings destination</h1>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return queryClient;
}
async function chooseRepository(name = 'First repository') {
  await waitFor(() => expect(repositoryButton()).toBeEnabled());
  await userEvent.click(repositoryButton());
  await userEvent.click(screen.getByRole('button', { name }));
}
async function loadedPage() {
  const queryClient = renderPage();
  await chooseRepository();
  await waitFor(() => expect(localeModeButton()).toBeEnabled());
  return queryClient;
}
async function chooseMode(button: () => HTMLElement, name: string) {
  await waitFor(() => expect(button()).toBeEnabled());
  await userEvent.click(button());
  await userEvent.click(screen.getByRole('button', { name }));
}
async function toggleJapanese(button = localeButton) {
  await userEvent.click(button());
  await userEvent.click(japanese());
  await userEvent.click(button());
}
async function clearSelection(button: () => HTMLElement) {
  await userEvent.click(button());
  await userEvent.click(screen.getByRole('button', { name: 'Clear' }));
  await userEvent.click(button());
}

describe('AdminRepositorySettingsPage', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    currentRole = 'ROLE_ADMIN';
    vi.mocked(fetchRepositories).mockResolvedValue([
      { id: 7, name: 'First repository' },
      { id: 8, name: 'Second repository' },
    ]);
    vi.mocked(fetchLocales).mockResolvedValue(
      ['en', 'fr', 'fr-CA', 'ja'].map((bcp47Tag) => ({ bcp47Tag })),
    );
    vi.mocked(fetchRepositoryTargetLocales).mockImplementation((id) =>
      Promise.resolve(targetSettings(id === 7 ? ['fr', 'fr-CA'] : ['ja'])),
    );
    vi.mocked(fetchRepositoryTranslationContext).mockResolvedValue(defaultContext);
    vi.mocked(fetchRepositoryGenerationExclusions).mockResolvedValue(generationSettings());
    vi.mocked(fetchIntegrityCheckerConfigurations).mockResolvedValue({
      configurations: [
        {
          id: 3,
          name: 'formatjs-monorepo',
          rules: [{ assetExtension: 'json', integrityCheckerType: 'FORMATJS' }],
          repositoryIds: [],
        },
      ],
      checkerTypes: ['FORMATJS'],
    });
    vi.mocked(fetchRepositoryIntegrityCheckers).mockResolvedValue({
      configurationId: null,
      configurationName: null,
      localRules: [{ assetExtension: 'properties', integrityCheckerType: 'MESSAGE_FORMAT' }],
      effectiveRules: [{ assetExtension: 'properties', integrityCheckerType: 'MESSAGE_FORMAT' }],
    });
    vi.mocked(fetchConfigurationHistory).mockResolvedValue({ items: [], nextBeforeId: null });
    vi.mocked(updateRepositorySettings).mockImplementation((_id, update) =>
      Promise.resolve(savedSettings(update)),
    );
  });
  afterEach(() => vi.restoreAllMocks());

  it('keeps one persistent Save for all sections and sends one atomic update', async () => {
    const queryClient = await loadedPage();
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries');
    expect(screen.getAllByRole('button', { name: 'Save changes' })).toHaveLength(1);
    expect(screen.getByRole('contentinfo', { name: 'Settings actions' })).toContainElement(
      saveButton(),
    );
    expect(saveButton()).toBeDisabled();
    await toggleJapanese();
    await chooseMode(contextButton, 'No related strings');
    await chooseMode(generationModeButton, 'Use global exclusions');
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositorySettings).toHaveBeenCalledExactlyOnceWith(7, {
      targetLocaleTags: ['fr', 'fr-CA', 'ja'],
      contextMode: 'NONE',
      generationExcludedLocaleTags: null,
      integrityCheckers: { configurationId: null },
    });
    expect(queryClient.getQueryData(['repository-target-locales', 7])).toEqual(
      targetSettings(['fr', 'fr-CA', 'ja']),
    );
    expect(queryClient.getQueryData(['repository-translation-context', 7])).toMatchObject({
      overrideMode: 'NONE',
    });
    expect(queryClient.getQueryData(['repository-generation-excluded-locales', 7])).toEqual(
      generationSettings(null),
    );
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['repositories'] });
    expect(invalidate).toHaveBeenCalledWith({
      queryKey: ['configuration-history', 'repository', 7],
    });
    expect(saveButton()).toBeDisabled();
    expect(discardButton()).toBeDisabled();
  });

  it('previews a shared configuration, saves it atomically, and restores repository-specific rules', async () => {
    await loadedPage();
    const integrityButton = () =>
      screen.getByRole('button', { name: 'Integrity checker configuration' });
    expect(screen.getByRole('group', { name: 'Effective integrity checkers' })).toHaveTextContent(
      'MESSAGE_FORMAT',
    );
    await chooseMode(integrityButton, 'formatjs-monorepo');
    expect(screen.getByRole('group', { name: 'Effective integrity checkers' })).toHaveTextContent(
      'FORMATJS',
    );
    expect(updateRepositorySettings).not.toHaveBeenCalled();
    await userEvent.click(discardButton());
    expect(integrityButton()).toHaveTextContent('Repository-specific checkers');
    await chooseMode(integrityButton, 'formatjs-monorepo');
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositorySettings).toHaveBeenLastCalledWith(7, {
      ...defaultUpdate,
      integrityCheckers: { configurationId: 3 },
    });
    await chooseMode(integrityButton, 'Repository-specific checkers');
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositorySettings).toHaveBeenLastCalledWith(7, defaultUpdate);
  });

  it('preserves every draft after an atomic failure and retries the complete request', async () => {
    let rejectSave!: (error: Error) => void;
    vi.mocked(updateRepositorySettings).mockReturnValueOnce(
      new Promise((_resolve, reject) => {
        rejectSave = reject;
      }),
    );
    await loadedPage();
    await toggleJapanese();
    await chooseMode(contextButton, 'Same asset');
    await clearSelection(exclusionsButton);
    await userEvent.click(saveButton());
    expect(repositoryButton()).toBeDisabled();
    expect(localeButton()).toBeDisabled();
    expect(contextButton()).toBeDisabled();
    expect(exclusionsButton()).toBeDisabled();
    expect(discardButton()).toBeDisabled();
    act(() => {
      rejectSave(new Error('Locale dependency prevents saving'));
    });
    expect(await screen.findByRole('alert')).toHaveTextContent('Locale dependency prevents saving');
    expect(contextButton()).toHaveTextContent('Same asset');
    await userEvent.click(localeButton());
    expect(japanese()).toBeChecked();
    await userEvent.click(localeButton());
    expect(
      screen.getByRole('group', { name: 'Effective generation exclusions' }),
    ).toHaveTextContent('None');
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    const update = {
      targetLocaleTags: ['fr', 'fr-CA', 'ja'],
      contextMode: 'ASSET',
      generationExcludedLocaleTags: [],
      integrityCheckers: { configurationId: null },
    };
    expect(vi.mocked(updateRepositorySettings).mock.calls).toEqual([
      [7, update],
      [7, update],
    ]);
  });

  it('discards all sections to the latest saved values after a background refresh', async () => {
    const queryClient = await loadedPage();
    await toggleJapanese();
    await chooseMode(contextButton, 'No related strings');
    await toggleJapanese(exclusionsButton);
    act(() => {
      queryClient.setQueryData(['repository-target-locales', 7], targetSettings(['fr']));
      queryClient.setQueryData(['repository-translation-context', 7], {
        ...defaultContext,
        overrideMode: 'ASSET',
        effectiveMode: 'ASSET',
        effectiveSource: 'REPOSITORY',
      });
      queryClient.setQueryData(
        ['repository-generation-excluded-locales', 7],
        generationSettings(['fr-CA']),
      );
    });
    expect(contextButton()).toHaveTextContent('No related strings');
    await userEvent.click(discardButton());
    expect(contextButton()).toHaveTextContent('Same asset');
    await userEvent.click(localeButton());
    expect(french()).toBeChecked();
    expect(canadianFrench()).not.toBeChecked();
    expect(japanese()).not.toBeChecked();
    await userEvent.click(localeButton());
    await userEvent.click(exclusionsButton());
    expect(canadianFrench()).toBeChecked();
    expect(japanese()).not.toBeChecked();
    expect(saveButton()).toBeDisabled();
    expect(updateRepositorySettings).not.toHaveBeenCalled();
  });

  it.each([
    {
      section: 'locales',
      fail: () =>
        vi
          .mocked(fetchRepositoryTargetLocales)
          .mockRejectedValueOnce(new Error('Section unavailable')),
      retry: 'Retry locales',
    },
    {
      section: 'context',
      fail: () =>
        vi
          .mocked(fetchRepositoryTranslationContext)
          .mockRejectedValueOnce(new Error('Section unavailable')),
      retry: 'Retry context',
    },
    {
      section: 'generation',
      fail: () =>
        vi
          .mocked(fetchRepositoryGenerationExclusions)
          .mockRejectedValueOnce(new Error('Section unavailable')),
      retry: 'Retry generation exclusions',
    },
    {
      section: 'integrity',
      fail: () =>
        vi
          .mocked(fetchRepositoryIntegrityCheckers)
          .mockRejectedValueOnce(new Error('Section unavailable')),
      retry: 'Retry integrity checkers',
    },
    {
      section: 'configurations',
      fail: () =>
        vi
          .mocked(fetchIntegrityCheckerConfigurations)
          .mockRejectedValueOnce(new Error('Section unavailable')),
      retry: 'Retry integrity checkers',
    },
  ])(
    'blocks the combined Save until $section loads successfully',
    async ({ section, fail, retry }) => {
      fail();
      renderPage();
      await chooseRepository();
      await screen.findByText('Section unavailable');
      if (section === 'context') await toggleJapanese();
      else await chooseMode(contextButton, 'Same asset');
      expect(saveButton()).toBeDisabled();
      await userEvent.click(screen.getByRole('button', { name: retry }));
      await waitFor(() => expect(saveButton()).toBeEnabled());
      expect(updateRepositorySettings).not.toHaveBeenCalled();
    },
  );

  it('waits for every section even when the other settings are already edited', async () => {
    let finishLoad!: (value: ReturnType<typeof generationSettings>) => void;
    vi.mocked(fetchRepositoryGenerationExclusions).mockReturnValue(
      new Promise((resolve) => {
        finishLoad = resolve;
      }),
    );
    await loadedPage();
    await chooseMode(contextButton, 'Same asset');
    expect(saveButton()).toBeDisabled();
    act(() => {
      finishLoad(generationSettings());
    });
    await waitFor(() => expect(saveButton()).toBeEnabled());
  });

  it('distinguishes inherited targets from an empty override and excludes the source only from targets', async () => {
    vi.mocked(fetchRepositoryTargetLocales).mockResolvedValue(targetSettings(['fr', 'ja'], null));
    await loadedPage();
    expect(localeButton()).toBeDisabled();
    await chooseMode(localeModeButton, 'Override locale list');
    await userEvent.click(localeButton());
    expect(french()).toBeChecked();
    expect(japanese()).toBeChecked();
    expect(screen.queryByRole('checkbox', { name: /^English\s*en\b/ })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Clear' }));
    await userEvent.click(localeButton());
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositorySettings).toHaveBeenLastCalledWith(7, {
      ...defaultUpdate,
      targetLocaleTags: [],
    });
    await chooseMode(localeModeButton, 'Use global locales');
    await userEvent.click(saveButton());
    await waitFor(() =>
      expect(updateRepositorySettings).toHaveBeenLastCalledWith(7, {
        ...defaultUpdate,
        targetLocaleTags: null,
      }),
    );
    await userEvent.click(exclusionsButton());
    expect(screen.getByRole('checkbox', { name: /^English\s*en\b/ })).toBeInTheDocument();
  });

  it('keeps unsaved override values when toggling inheritance and discards to the refreshed global list', async () => {
    vi.mocked(fetchRepositoryTargetLocales).mockResolvedValue(targetSettings(['fr', 'ja'], null));
    const queryClient = await loadedPage();
    await chooseMode(localeModeButton, 'Override locale list');
    await userEvent.click(localeButton());
    await userEvent.click(french());
    await userEvent.click(localeButton());
    await chooseMode(localeModeButton, 'Use global locales');
    await chooseMode(localeModeButton, 'Override locale list');
    act(() => {
      queryClient.setQueryData(
        ['repository-target-locales', 7],
        targetSettings(['fr-CA'], null, ['en', 'fr-CA']),
      );
    });
    await userEvent.click(localeButton());
    expect(japanese()).toBeChecked();
    expect(french()).not.toBeChecked();
    await userEvent.click(localeButton());
    await userEvent.click(discardButton());
    expect(localeModeButton()).toHaveTextContent('Use global locales');
    expect(screen.getByRole('group', { name: 'Effective translation locales' })).toHaveTextContent(
      'fr-CA',
    );
    expect(saveButton()).toBeDisabled();
  });

  it('inherits exclusions including source, supports an empty replacement and restores inheritance', async () => {
    vi.mocked(fetchRepositoryGenerationExclusions).mockResolvedValue(generationSettings(null));
    await loadedPage();
    await chooseMode(generationModeButton, 'Override exclusions');
    await userEvent.click(exclusionsButton());
    expect(screen.getByRole('checkbox', { name: /^English\s*en\b/ })).toBeChecked();
    expect(japanese()).toBeChecked();
    await userEvent.click(screen.getByRole('button', { name: 'Clear' }));
    await userEvent.click(exclusionsButton());
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositorySettings).toHaveBeenLastCalledWith(7, {
      ...defaultUpdate,
      generationExcludedLocaleTags: [],
    });
    await chooseMode(generationModeButton, 'Use global exclusions');
    await userEvent.click(saveButton());
    await waitFor(() =>
      expect(updateRepositorySettings).toHaveBeenLastCalledWith(7, {
        ...defaultUpdate,
        generationExcludedLocaleTags: null,
      }),
    );
  });

  it('saves NONE as an explicit context and null as the server default', async () => {
    await loadedPage();
    await chooseMode(contextButton, 'No related strings');
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositorySettings).toHaveBeenLastCalledWith(7, {
      ...defaultUpdate,
      contextMode: 'NONE',
    });
    await chooseMode(contextButton, 'Use server default');
    await userEvent.click(saveButton());
    await waitFor(() =>
      expect(updateRepositorySettings).toHaveBeenLastCalledWith(7, defaultUpdate),
    );
  });

  it.each(['locales', 'context', 'generation'])(
    'guards repository switching with an unsaved $0 draft',
    async (section) => {
      const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
      await loadedPage();
      if (section === 'context') await chooseMode(contextButton, 'Same asset');
      else await toggleJapanese(section === 'locales' ? localeButton : exclusionsButton);
      await chooseRepository('Second repository');
      expect(confirm).toHaveBeenCalledOnce();
      expect(repositoryButton()).toHaveTextContent('First repository');
      confirm.mockReturnValue(true);
      await chooseRepository('Second repository');
      await waitFor(() => expect(localeButton()).toBeEnabled());
      expect(saveButton()).toBeDisabled();
      expect(contextButton()).toHaveTextContent('Use server default');
      expect(fetchConfigurationHistory).not.toHaveBeenCalled();
      await userEvent.click(screen.getByRole('button', { name: 'View history' }));
      await waitFor(() => expect(fetchConfigurationHistory).toHaveBeenCalledWith(8, undefined));
    },
  );

  it('retries a failed catalog without enabling a partial save', async () => {
    vi.mocked(fetchLocales).mockRejectedValue(new Error('Catalog unavailable'));
    renderPage();
    await chooseRepository();
    await screen.findByText('Catalog unavailable');
    await chooseMode(contextButton, 'Same asset');
    expect(saveButton()).toBeDisabled();
    vi.mocked(fetchLocales).mockResolvedValue(['en', 'fr', 'ja'].map((bcp47Tag) => ({ bcp47Tag })));
    await userEvent.click(screen.getByRole('button', { name: 'Retry locales' }));
    await waitFor(() => expect(saveButton()).toBeEnabled());
  });

  it('keeps settings usable when history fails and does not save while retrying history', async () => {
    vi.mocked(fetchConfigurationHistory).mockRejectedValueOnce(new Error('History unavailable'));
    await loadedPage();
    await chooseMode(contextButton, 'Same asset');
    await userEvent.click(screen.getByRole('button', { name: 'View history' }));
    await screen.findByText('History unavailable');
    await userEvent.click(screen.getByRole('button', { name: 'Retry history' }));
    await screen.findByText('No configuration changes recorded yet.');
    await userEvent.click(screen.getByRole('button', { name: 'Close history' }));
    expect(saveButton()).toBeEnabled();
    expect(updateRepositorySettings).not.toHaveBeenCalled();
  });

  it('loads previous context into the draft and preserves another unsaved section until Save', async () => {
    vi.mocked(fetchConfigurationHistory).mockResolvedValue({
      items: [
        {
          id: 20,
          createdDate: '2026-01-10T12:00:00Z',
          createdBy: 'admin@example.com',
          action: 'TRANSLATION_CONTEXT_UPDATED',
          before: { contextMode: 'ASSET' },
          after: { contextMode: null },
        },
      ],
      nextBeforeId: null,
    });
    await loadedPage();
    await toggleJapanese();
    await userEvent.click(screen.getByRole('button', { name: 'View history' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Restore previous values' }));
    expect(screen.getByRole('dialog')).toHaveTextContent('Same asset');
    await userEvent.click(screen.getByRole('button', { name: 'Use these values' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(contextButton()).toHaveTextContent('Same asset');
    expect(updateRepositorySettings).not.toHaveBeenCalled();
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositorySettings).toHaveBeenLastCalledWith(7, {
      ...defaultUpdate,
      targetLocaleTags: ['fr', 'fr-CA', 'ja'],
      contextMode: 'ASSET',
    });
  });

  it('stages inherited locale restoration as an explicit override and can discard it', async () => {
    vi.mocked(fetchRepositoryTargetLocales).mockResolvedValue(targetSettings(['fr', 'ja'], null));
    vi.mocked(fetchConfigurationHistory).mockResolvedValue({
      items: [
        {
          id: 20,
          createdDate: '2026-01-10T12:00:00Z',
          createdBy: 'admin@example.com',
          action: 'GLOBAL_LOCALES_INHERITED',
          before: { targetLocaleTags: null, effectiveTargetLocaleTags: ['fr'] },
          after: { targetLocaleTags: null, effectiveTargetLocaleTags: ['fr', 'ja'] },
        },
      ],
      nextBeforeId: null,
    });
    await loadedPage();
    await userEvent.click(screen.getByRole('button', { name: 'View history' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Restore previous values' }));
    await userEvent.click(screen.getByRole('button', { name: 'Use these values' }));
    expect(localeModeButton()).toHaveTextContent('Override locale list');
    expect(screen.getByLabelText('Effective translation locales')).toHaveTextContent('fr');
    expect(updateRepositorySettings).not.toHaveBeenCalled();
    await userEvent.click(discardButton());
    expect(localeModeButton()).toHaveTextContent('Use global locales');
    expect(saveButton()).toBeDisabled();
  });

  it('restores a named integrity configuration without discarding other draft fields', async () => {
    vi.mocked(fetchConfigurationHistory).mockResolvedValue({
      items: [
        {
          id: 30,
          createdDate: '2026-01-10T12:00:00Z',
          createdBy: 'admin@example.com',
          action: 'SETTINGS_UPDATED',
          before: {
            integrityCheckerConfigurationId: 3,
            integrityCheckerConfigurationName: 'formatjs-monorepo',
          },
          after: { integrityCheckerConfigurationId: null, integrityCheckerConfigurationName: null },
        },
      ],
      nextBeforeId: null,
    });
    await loadedPage();
    await toggleJapanese();
    await userEvent.click(screen.getByRole('button', { name: 'View history' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Restore previous values' }));
    expect(screen.getByRole('dialog')).toHaveTextContent('formatjs-monorepo');
    await userEvent.click(screen.getByRole('button', { name: 'Use these values' }));
    expect(
      screen.getByRole('button', { name: 'Integrity checker configuration' }),
    ).toHaveTextContent('formatjs-monorepo');
    expect(updateRepositorySettings).not.toHaveBeenCalled();
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositorySettings).toHaveBeenLastCalledWith(7, {
      ...defaultUpdate,
      targetLocaleTags: ['fr', 'fr-CA', 'ja'],
      integrityCheckers: { configurationId: 3 },
    });
  });

  it.each(['ROLE_PM', 'ROLE_TRANSLATOR', 'ROLE_USER'])(
    'redirects %s before loading settings or history',
    async (role) => {
      currentRole = role;
      renderPage();
      await screen.findByRole('heading', { name: 'My settings destination' });
      expect(fetchRepositories).not.toHaveBeenCalled();
      expect(fetchRepositoryTargetLocales).not.toHaveBeenCalled();
      expect(fetchConfigurationHistory).not.toHaveBeenCalled();
    },
  );
});
