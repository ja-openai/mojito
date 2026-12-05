import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import * as history from '../../api/configuration-history';
import {
  fetchGenerationExcludedLocales,
  fetchRepositoryGenerationExclusions,
  updateRepositoryGenerationExclusionOverride,
} from '../../api/generation-settings';
import {
  fetchIntegrityCheckerConfigurations,
  fetchRepositoryIntegrityCheckers,
  updateRepositoryIntegrityCheckers,
} from '../../api/integrity-checker-configurations';
import { fetchLocales } from '../../api/locales';
import { fetchRepositories } from '../../api/repositories';
import {
  fetchRepositoryTargetLocales,
  fetchRepositoryTranslationContext,
  type RepositoryTargetLocales,
  type RepositoryTranslationContext,
  type RepositoryTranslationContextMode,
  updateGlobalRepositoryLocaleSettings,
  updateRepositoryTargetLocaleOverride,
  updateRepositoryTranslationContext,
} from '../../api/repository-settings';
import {
  applyGlobalTranslationLocales,
  fetchGlobalTranslationLocales,
} from '../../api/translation-locales';
import { AdminRepositorySettingsPage } from './AdminRepositorySettingsPage';

let currentRole = 'ROLE_ADMIN';
vi.mock('../../hooks/useUser', () => ({ useUser: () => ({ role: currentRole }) }));
vi.mock('../../api/locales', () => ({ fetchLocales: vi.fn() }));
vi.mock('../../api/repositories', () => ({ fetchRepositories: vi.fn() }));
vi.mock('../../api/repository-settings', () => ({
  updateGlobalRepositoryLocaleSettings: vi.fn(),
  fetchRepositoryTargetLocales: vi.fn(),
  updateRepositoryTargetLocaleOverride: vi.fn(),
  fetchRepositoryTranslationContext: vi.fn(),
  updateRepositoryTranslationContext: vi.fn(),
}));

vi.mock('../../api/translation-locales', () => ({
  fetchGlobalTranslationLocales: vi.fn(),
  updateGlobalTranslationLocales: vi.fn(),
  applyGlobalTranslationLocales: vi.fn(),
}));
vi.mock('../../api/generation-settings', () => ({
  fetchGenerationExcludedLocales: vi.fn(),
  updateGenerationExcludedLocales: vi.fn(),
  fetchRepositoryGenerationExclusions: vi.fn(),
  updateRepositoryGenerationExclusionOverride: vi.fn(),
}));
vi.mock(import('../../api/integrity-checker-configurations'), async (importOriginal) => ({
  ...(await importOriginal()),
  fetchIntegrityCheckerConfigurations: vi.fn(),
  fetchRepositoryIntegrityCheckers: vi.fn(),
  updateRepositoryIntegrityCheckers: vi.fn(),
}));
const localRules = [{ assetExtension: 'xml', integrityCheckerType: 'MESSAGE_FORMAT' }];
const defaultContext: RepositoryTranslationContext = {
  overrideMode: null,
  defaultMode: 'USAGES',
  recommendationMode: 'INHERIT',
  defaultRecommendationMode: 'AUTO',
  effectiveRecommendationMode: 'AUTO',
  configuredTranslateType: null,
  configuredRelatedStringsType: null,
  effectiveTranslateType: 'TARGET_ONLY_NEW',
  effectiveRelatedStringsType: 'USAGES',
  recommendationStatus: null,
  recommendedTranslateType: null,
  recommendedRelatedStringsType: null,
};
const modeButton = () => screen.getByRole('button', { name: 'Mode selection' });
const contextButton = () => screen.getByRole('button', { name: 'Related strings' });
async function chooseMode(name: string) {
  await waitFor(() => expect(modeButton()).toBeEnabled());
  await userEvent.click(modeButton());
  await userEvent.click(within(screen.getByRole('menu')).getByText(name, { exact: true }));
}
function manualSettings(context: RepositoryTranslationContextMode) {
  return {
    recommendationMode: 'MANUAL',
    overrideMode: null,
    configuredTranslateType: 'TARGET_ONLY_NEW',
    configuredRelatedStringsType: context,
  };
}
const generationModeButton = () =>
  screen.getByRole('button', { name: 'Generation exclusion mode' });
async function chooseGenerationMode(name: string) {
  await waitFor(() => expect(generationModeButton()).toBeEnabled());
  await userEvent.click(generationModeButton());
  await userEvent.click(screen.getByRole('button', { name }));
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
const exclusionsButton = () =>
  screen.getByRole('button', { name: 'Repository generation exclusions' });
async function chooseContext(name: string) {
  if (!screen.queryByRole('button', { name: 'Related strings' })) await chooseMode('Manual');
  await userEvent.click(contextButton());
  await userEvent.click(within(screen.getByRole('menu')).getByText(name));
}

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

function targetSettings(
  targetLocaleTags: string[],
  overrideLocaleTags: string[] | null = targetLocaleTags,
  globalLocaleTags = ['en', 'fr', 'ja'],
): RepositoryTargetLocales {
  return { sourceLocaleTag: 'en', targetLocaleTags, overrideLocaleTags, globalLocaleTags };
}

const localeModeButton = () => screen.getByRole('button', { name: 'Translation locale mode' });
async function chooseLocaleMode(name: string) {
  await waitFor(() => expect(localeModeButton()).toBeEnabled());
  await userEvent.click(localeModeButton());
  await userEvent.click(screen.getByRole('button', { name }));
}

const repositoryButton = () => screen.getByRole('button', { name: 'Repository' });
const localeButton = () => screen.getByRole('button', { name: 'Target locales' });
const saveButton = () => screen.getByRole('button', { name: 'Save changes' });
const french = () => screen.getByRole('checkbox', { name: /^French\s*fr\b/ });
const canadianFrench = () => screen.getByRole('checkbox', { name: /^French \(Canada\)\s*fr-CA\b/ });
const japanese = () => screen.getByRole('checkbox', { name: /^Japanese\s*ja\b/ });

async function chooseRepository(name: string | RegExp = 'First repository') {
  await waitFor(() => expect(repositoryButton()).toBeEnabled());
  await userEvent.click(repositoryButton());
  await userEvent.click(screen.getByRole('button', { name }));
}

async function openGlobalLocalePicker(sectionName: string, pickerName: string) {
  await userEvent.click(screen.getByText(sectionName));
  const section = within(await screen.findByRole('region', { name: sectionName }));
  const picker = section.getByRole('button', { name: pickerName });
  await waitFor(() => expect(picker).toBeEnabled());
  return picker;
}

async function clearGlobalLocales(picker: HTMLElement) {
  await userEvent.click(picker);
  await userEvent.click(within(screen.getByRole('menu')).getByRole('button', { name: 'Clear' }));
  await userEvent.click(picker);
}

async function loadedPage() {
  const queryClient = renderPage();
  await chooseRepository();
  await waitFor(() => expect(localeButton()).toBeEnabled());
  return queryClient;
}

describe('AdminRepositorySettingsPage', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    currentRole = 'ROLE_ADMIN';
    vi.mocked(fetchGlobalTranslationLocales).mockResolvedValue(['fr']);
    vi.mocked(updateGlobalRepositoryLocaleSettings).mockImplementation((patch) =>
      Promise.resolve(patch),
    );
    vi.mocked(fetchGenerationExcludedLocales).mockResolvedValue(['ja']);
    vi.mocked(fetchIntegrityCheckerConfigurations).mockResolvedValue({
      configurations: [{ id: 4, name: 'No checks', rules: [], repositoryIds: [] }],
      checkerTypes: ['MESSAGE_FORMAT'],
    });
    vi.mocked(fetchRepositoryIntegrityCheckers).mockResolvedValue({
      configurationId: null,
      configurationName: null,
      localRules,
      effectiveRules: localRules,
    });
    vi.mocked(updateRepositoryIntegrityCheckers).mockImplementation((_id, configurationId) =>
      Promise.resolve({
        configurationId,
        configurationName: configurationId === null ? null : 'No checks',
        localRules,
        effectiveRules: configurationId === null ? localRules : [],
      }),
    );
    vi.mocked(fetchRepositoryTranslationContext).mockResolvedValue(defaultContext);
    vi.mocked(updateRepositoryTranslationContext).mockImplementation((_id, update) =>
      Promise.resolve({
        ...defaultContext,
        ...update,
        effectiveRecommendationMode:
          update.recommendationMode === 'INHERIT' ? 'AUTO' : update.recommendationMode,
      }),
    );
    vi.mocked(fetchRepositoryGenerationExclusions).mockResolvedValue(generationSettings());
    vi.mocked(updateRepositoryGenerationExclusionOverride).mockImplementation((_id, tags) =>
      Promise.resolve(generationSettings(tags)),
    );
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
    vi.mocked(updateRepositoryTargetLocaleOverride).mockImplementation((_id, overrideLocaleTags) =>
      Promise.resolve(targetSettings(overrideLocaleTags ?? ['fr', 'ja'], overrideLocaleTags)),
    );
  });

  afterEach(() => vi.restoreAllMocks());

  it('saves both global drafts together after switching repositories and retries a failed save', async () => {
    vi.mocked(updateGlobalRepositoryLocaleSettings).mockRejectedValueOnce(
      new Error('Save unavailable'),
    );
    const client = renderPage();
    expect(screen.getByText('Global repository settings').closest('details')).toHaveAttribute(
      'open',
    );
    expect(screen.getByRole('link', { name: 'Manage checker configurations' })).toHaveAttribute(
      'href',
      '/settings/system/integrity-checkers',
    );
    expect(
      screen.getByRole('link', { name: 'Edit global AI translation settings' }),
    ).toHaveAttribute('href', '/settings/system/ai-translate');

    const translation = await openGlobalLocalePicker(
      'Global translation locales',
      'Translation locales',
    );
    const generation = await openGlobalLocalePicker(
      'Global generation exclusions',
      'Excluded locales',
    );
    const save = screen.getByRole('button', { name: 'Save global repository settings' });
    expect(save).toHaveTextContent(/^Save$/);
    expect(save).toBeDisabled();
    expect(screen.getAllByRole('button', { name: /^Save/ })).toEqual([save]);
    expect(screen.queryByRole('button', { name: 'Clear selection' })).not.toBeInTheDocument();
    await clearGlobalLocales(translation);
    await clearGlobalLocales(generation);
    expect(screen.getByRole('button', { name: 'Apply to repositories…' })).toBeDisabled();
    await userEvent.click(screen.getByText('Global translation locales'));
    await chooseRepository();
    await chooseRepository('Second repository');
    await chooseContext('Same asset');

    const changes = { targetLocaleTags: [], generationExcludedLocaleTags: [] };
    await userEvent.click(save);
    expect(await screen.findByRole('alert')).toHaveTextContent('Save unavailable');
    expect(client.getQueryData(['global-translation-locales'])).toEqual(['fr']);
    expect(client.getQueryData(['generation-excluded-locales'])).toEqual(['ja']);
    await userEvent.click(save);
    await waitFor(() => expect(save).toBeDisabled());
    expect(
      vi.mocked(updateGlobalRepositoryLocaleSettings).mock.calls.map(([patch]) => patch),
    ).toEqual([changes, changes]);
    expect(client.getQueryData(['global-translation-locales'])).toEqual([]);
    expect(client.getQueryData(['generation-excluded-locales'])).toEqual([]);
    expect(applyGlobalTranslationLocales).not.toHaveBeenCalled();
    expect(updateRepositoryTranslationContext).not.toHaveBeenCalled();

    await userEvent.click(saveButton());
    await waitFor(() =>
      expect(updateRepositoryTranslationContext).toHaveBeenCalledWith(8, manualSettings('ASSET')),
    );
    expect(updateGlobalRepositoryLocaleSettings).toHaveBeenCalledTimes(2);
  });

  it('discards edits across both sections and saves just the changed global list', async () => {
    renderPage();
    const translation = await openGlobalLocalePicker(
      'Global translation locales',
      'Translation locales',
    );
    const generation = await openGlobalLocalePicker(
      'Global generation exclusions',
      'Excluded locales',
    );
    const discard = screen.getByRole('button', {
      name: 'Discard changes to global repository settings',
    });
    const save = screen.getByRole('button', { name: 'Save global repository settings' });
    expect(discard).toHaveTextContent(/^Discard$/);
    await clearGlobalLocales(translation);
    await clearGlobalLocales(generation);
    await userEvent.click(discard);
    expect(translation).toHaveTextContent('French');
    expect(generation).toHaveTextContent('Japanese');
    expect(save).toBeDisabled();
    expect(updateGlobalRepositoryLocaleSettings).not.toHaveBeenCalled();

    await clearGlobalLocales(generation);
    await userEvent.click(screen.getByRole('button', { name: 'Apply to repositories…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Apply global translation locales' });
    expect(dialog).toHaveTextContent('Saved global locales: fr');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(updateGlobalRepositoryLocaleSettings).not.toHaveBeenCalled();
    await userEvent.click(save);
    await waitFor(() => expect(save).toBeDisabled());
    expect(
      vi.mocked(updateGlobalRepositoryLocaleSettings).mock.calls.map(([patch]) => patch),
    ).toEqual([{ generationExcludedLocaleTags: [] }]);
  });

  it('uses the shared Save to select an empty configuration and restores local checks from history', async () => {
    vi.spyOn(history, 'fetchConfigurationHistory').mockResolvedValue({
      items: [
        {
          id: 9,
          createdDate: '2026-01-10T12:00:00Z',
          before: { integrityConfigurationId: null },
          after: { integrityConfigurationId: 4 },
        },
      ],
      nextBeforeId: null,
    });
    await loadedPage();
    const picker = screen.getByRole('button', { name: 'Checker configuration' });
    await waitFor(() => expect(picker).toBeEnabled());
    expect(screen.getByText('MESSAGE_FORMAT', { exact: false })).toBeVisible();
    await userEvent.click(picker);
    await userEvent.click(screen.getByRole('button', { name: 'No checks' }));
    expect(screen.getByText('No configured checkers.')).toBeVisible();
    expect(updateRepositoryIntegrityCheckers).not.toHaveBeenCalled();
    await userEvent.click(saveButton());
    await waitFor(() => expect(saveButton()).toBeDisabled());
    expect(updateRepositoryIntegrityCheckers).toHaveBeenCalledExactlyOnceWith(7, 4);
    await chooseContext('Same asset');
    await userEvent.click(screen.getByRole('button', { name: 'View history' }));
    const changes = await screen.findByRole('table', { name: 'Configuration changes' });
    expect(changes).toHaveTextContent('Repository-specific rules');
    expect(changes).toHaveTextContent('No checks');
    await userEvent.click(screen.getByRole('button', { name: 'Restore previous values' }));
    await userEvent.click(screen.getByRole('button', { name: 'Use these values' }));
    expect(picker).toHaveTextContent('Repository-specific rules');
    expect(screen.getByText('MESSAGE_FORMAT', { exact: false })).toBeVisible();
    expect(updateRepositoryIntegrityCheckers).toHaveBeenCalledTimes(1);
    await userEvent.click(saveButton());
    await waitFor(() => expect(saveButton()).toBeDisabled());
    expect(updateRepositoryIntegrityCheckers).toHaveBeenLastCalledWith(7, null);
    expect(updateRepositoryTranslationContext).toHaveBeenCalledExactlyOnceWith(
      7,
      manualSettings('ASSET'),
    );
    expect(updateRepositoryTargetLocaleOverride).not.toHaveBeenCalled();
    expect(updateRepositoryGenerationExclusionOverride).not.toHaveBeenCalled();
  });

  it.each(['Manual', 'Auto with a hint'])(
    'preserves %s when reviewing an incompatible historical context override',
    async (mode) => {
      vi.spyOn(history, 'fetchConfigurationHistory').mockResolvedValue({
        items: [
          {
            id: 1,
            createdDate: '2026-01-10T12:00:00Z',
            before: { contextMode: 'ID_PREFIX' },
            after: { contextMode: null },
          },
        ],
        nextBeforeId: null,
      });
      await loadedPage();
      await chooseMode(mode);
      await chooseContext('Same asset');
      async function review() {
        await userEvent.click(screen.getByRole('button', { name: 'View history' }));
        await userEvent.click(
          await screen.findByRole('button', { name: 'Restore previous values' }),
        );
      }
      await review();
      expect(screen.getByRole('button', { name: 'Use these values' })).toBeDisabled();
      expect(screen.getByText(/Select Auto or Use global in the draft/)).toBeVisible();
      await userEvent.click(screen.getByRole('button', { name: 'Close history' }));
      expect(modeButton()).toHaveTextContent(mode);
      expect(contextButton()).toHaveTextContent('Same asset');
      await chooseMode('Auto');
      await review();
      await userEvent.click(screen.getByRole('button', { name: 'Use these values' }));
      await userEvent.click(saveButton());
      expect(updateRepositoryTranslationContext).toHaveBeenCalledExactlyOnceWith(7, {
        recommendationMode: 'AUTO',
        configuredTranslateType: null,
        configuredRelatedStringsType: null,
        overrideMode: 'ID_PREFIX',
      });
    },
  );

  it('restores a target override while context has a draft and checker settings are unavailable', async () => {
    vi.mocked(fetchRepositoryIntegrityCheckers).mockRejectedValue(
      new Error('Checkers unavailable'),
    );
    vi.spyOn(history, 'fetchConfigurationHistory').mockResolvedValue({
      items: [
        {
          id: 1,
          createdDate: '2026-01-10T12:00:00Z',
          before: { targetLocaleTags: ['ja'] },
          after: { targetLocaleTags: null },
        },
      ],
      nextBeforeId: null,
    });
    await loadedPage();
    await chooseContext('Same asset');
    await userEvent.click(screen.getByRole('button', { name: 'View history' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Restore previous values' }));
    expect(screen.getByRole('table', { name: 'Restore preview' })).toHaveTextContent('ja');
    await userEvent.click(screen.getByRole('button', { name: 'Use these values' }));
    expect(updateRepositoryTargetLocaleOverride).not.toHaveBeenCalled();
    expect(updateRepositoryTranslationContext).not.toHaveBeenCalled();
    await userEvent.click(saveButton());
    await waitFor(() =>
      expect(updateRepositoryTargetLocaleOverride).toHaveBeenCalledWith(7, ['ja']),
    );
    expect(updateRepositoryTranslationContext).toHaveBeenCalledWith(7, manualSettings('ASSET'));
    expect(updateRepositoryGenerationExclusionOverride).not.toHaveBeenCalled();
  });

  it('waits for a repository, excludes the source, and saves additions and removals', async () => {
    const queryClient = renderPage();
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries');
    expect(fetchRepositoryTargetLocales).not.toHaveBeenCalled();
    expect(screen.queryByRole('button', { name: 'Target locales' })).not.toBeInTheDocument();
    await chooseRepository();
    await waitFor(() => expect(localeButton()).toBeEnabled());
    expect(screen.getByText(/Source locale:/)).toHaveTextContent('English (en)');
    await userEvent.click(localeButton());
    expect(screen.queryByRole('checkbox', { name: /^English\s*en\b/ })).not.toBeInTheDocument();
    expect(french()).toBeChecked();
    expect(canadianFrench()).toBeChecked();
    await userEvent.click(canadianFrench());
    await userEvent.click(japanese());
    await userEvent.click(localeButton());
    expect(updateRepositoryTargetLocaleOverride).not.toHaveBeenCalled();
    await userEvent.click(saveButton());

    await waitFor(() => expect(saveButton()).toBeDisabled());
    expect(vi.mocked(updateRepositoryTargetLocaleOverride).mock.calls[0]).toEqual([
      7,
      ['fr', 'ja'],
    ]);
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['repositories'] });
    await userEvent.click(localeButton());
    expect(french()).toBeChecked();
    expect(japanese()).toBeChecked();
    expect(canadianFrench()).not.toBeChecked();
  });

  it('keeps glossary targets explicit while allowing generation inheritance', async () => {
    vi.mocked(fetchRepositories).mockResolvedValue([
      { id: 7, name: 'First repository', isGlossary: true },
    ]);
    renderPage();
    await chooseRepository(/First repository.*Glossary/);
    await waitFor(() => expect(localeButton()).toBeEnabled());
    expect(
      screen.queryByRole('button', { name: 'Translation locale mode' }),
    ).not.toBeInTheDocument();
    expect(localeButton()).toBeEnabled();
    await chooseGenerationMode('Use global exclusions');
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositoryGenerationExclusionOverride).toHaveBeenCalledWith(7, null);
    expect(updateRepositoryTargetLocaleOverride).not.toHaveBeenCalled();
  });

  it('supports clearing all targets and resetting an unsaved draft', async () => {
    await loadedPage();
    await userEvent.click(localeButton());
    await userEvent.click(screen.getByRole('button', { name: 'Clear' }));
    await userEvent.click(localeButton());
    await chooseContext('Same asset');
    await userEvent.click(screen.getByRole('button', { name: 'Discard changes' }));
    expect(saveButton()).toBeDisabled();
    expect(modeButton()).toHaveTextContent('Auto');
    expect(updateRepositoryTranslationContext).not.toHaveBeenCalled();
    expect(updateRepositoryTargetLocaleOverride).not.toHaveBeenCalled();
    await userEvent.click(localeButton());
    expect(french()).toBeChecked();
    await userEvent.click(screen.getByRole('button', { name: 'Clear' }));
    await userEvent.click(localeButton());
    await userEvent.click(saveButton());

    await waitFor(() => expect(saveButton()).toBeDisabled());
    expect(vi.mocked(updateRepositoryTargetLocaleOverride).mock.calls[0]).toEqual([7, []]);
    expect(localeModeButton()).toHaveTextContent('Override locale list');
  });

  it('shows inherited targets without the source and seeds a complete override from the global list', async () => {
    vi.mocked(fetchRepositoryTargetLocales).mockResolvedValue(targetSettings(['fr', 'ja'], null));
    renderPage();
    await chooseRepository();
    await waitFor(() => expect(localeModeButton()).toBeEnabled());
    expect(localeModeButton()).toHaveTextContent('Use global locales');
    expect(localeButton()).toBeDisabled();
    expect(screen.getByRole('group', { name: 'Effective translation locales' })).toHaveTextContent(
      'Effective translation locales: fr, ja',
    );
    await chooseLocaleMode('Override locale list');
    await userEvent.click(localeButton());
    expect(french()).toBeChecked();
    expect(japanese()).toBeChecked();
    expect(screen.queryByRole('checkbox', { name: /^English\s*en\b/ })).not.toBeInTheDocument();
    await userEvent.click(french());
    await userEvent.click(localeButton());
    await userEvent.click(saveButton());
    await waitFor(() => expect(saveButton()).toBeDisabled());
    expect(updateRepositoryTargetLocaleOverride).toHaveBeenLastCalledWith(7, ['ja']);
    expect(localeModeButton()).toHaveTextContent('Override locale list');
  });

  it('saves global inheritance as null and retains that choice after a failed save', async () => {
    vi.mocked(updateRepositoryTargetLocaleOverride).mockRejectedValueOnce(
      new Error('Locale update rejected'),
    );
    await loadedPage();
    await chooseLocaleMode('Use global locales');
    expect(localeButton()).toBeDisabled();
    await userEvent.click(saveButton());
    expect(await screen.findByRole('alert')).toHaveTextContent('Locale update rejected');
    expect(localeModeButton()).toHaveTextContent('Use global locales');
    expect(saveButton()).toBeEnabled();
    await userEvent.click(saveButton());
    await waitFor(() => expect(saveButton()).toBeDisabled());
    expect(vi.mocked(updateRepositoryTargetLocaleOverride).mock.calls).toEqual([
      [7, null],
      [7, null],
    ]);
    expect(localeButton()).toBeDisabled();
  });

  it('preserves an override draft when switching modes and resets to the latest inherited list', async () => {
    vi.mocked(fetchRepositoryTargetLocales).mockResolvedValue(targetSettings(['fr', 'ja'], null));
    const queryClient = renderPage();
    await chooseRepository();
    await chooseLocaleMode('Override locale list');
    await userEvent.click(localeButton());
    await userEvent.click(french());
    await userEvent.click(localeButton());
    await chooseLocaleMode('Use global locales');
    await chooseLocaleMode('Override locale list');
    await userEvent.click(localeButton());
    expect(french()).not.toBeChecked();
    expect(japanese()).toBeChecked();
    act(() => {
      queryClient.setQueryData(
        ['repository-target-locales', 7],
        targetSettings(['fr-CA'], null, ['en', 'fr-CA']),
      );
    });
    expect(japanese()).toBeChecked();
    expect(canadianFrench()).not.toBeChecked();
    await userEvent.click(localeButton());
    await userEvent.click(screen.getByRole('button', { name: 'Discard changes' }));
    expect(localeModeButton()).toHaveTextContent('Use global locales');
    expect(localeButton()).toBeDisabled();
    expect(screen.getByRole('group', { name: 'Effective translation locales' })).toHaveTextContent(
      'Effective translation locales: fr-CA',
    );
    expect(saveButton()).toBeDisabled();
  });

  it('refreshes an inherited list without creating a draft', async () => {
    vi.mocked(fetchRepositoryTargetLocales).mockResolvedValue(targetSettings(['fr'], null, ['fr']));
    const queryClient = renderPage();
    await chooseRepository();
    await waitFor(() => expect(localeModeButton()).toBeEnabled());
    act(() => {
      queryClient.setQueryData(
        ['repository-target-locales', 7],
        targetSettings(['fr', 'ja'], null),
      );
    });
    await waitFor(() =>
      expect(
        screen.getByRole('group', { name: 'Effective translation locales' }),
      ).toHaveTextContent('fr, ja'),
    );
    expect(saveButton()).toBeDisabled();
    expect(updateRepositoryTargetLocaleOverride).not.toHaveBeenCalled();
  });

  it('retains the failed draft and allows retrying a rejected save', async () => {
    vi.mocked(updateRepositoryTargetLocaleOverride).mockRejectedValueOnce(
      new Error('fr-CA still inherits from fr'),
    );
    await loadedPage();
    await userEvent.click(localeButton());
    await userEvent.click(french());
    await userEvent.click(localeButton());
    await userEvent.click(saveButton());
    expect(await screen.findByRole('alert')).toHaveTextContent('fr-CA still inherits from fr');
    await userEvent.click(localeButton());
    expect(french()).not.toBeChecked();
    expect(canadianFrench()).toBeChecked();
    await userEvent.click(localeButton());
    await userEvent.click(saveButton());

    await waitFor(() => expect(saveButton()).toBeDisabled());
    expect(vi.mocked(updateRepositoryTargetLocaleOverride).mock.calls).toEqual([
      [7, ['fr-CA']],
      [7, ['fr-CA']],
    ]);
  });

  it('blocks saving after a failed load and retries the selected repository', async () => {
    vi.mocked(fetchRepositoryTargetLocales).mockRejectedValueOnce(new Error('Offline'));
    renderPage();
    await chooseRepository();
    expect(await screen.findByRole('alert')).toHaveTextContent('Offline');
    expect(saveButton()).toBeDisabled();
    expect(localeButton()).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: 'Retry locales' }));
    await waitFor(() => expect(localeButton()).toBeEnabled());
    expect(fetchRepositoryTargetLocales).toHaveBeenLastCalledWith(7);
    expect(updateRepositoryTargetLocaleOverride).not.toHaveBeenCalled();
  });

  it('retries a failed repository list without saving configuration', async () => {
    vi.mocked(fetchRepositories).mockRejectedValueOnce(new Error('Repository list unavailable'));
    renderPage();
    await screen.findByText('Repository list unavailable');
    await userEvent.click(screen.getByRole('button', { name: 'Retry repositories' }));
    await chooseRepository();
    await waitFor(() => expect(localeButton()).toBeEnabled());
    expect(updateRepositoryTargetLocaleOverride).not.toHaveBeenCalled();
  });

  it('requires the locale catalog to load before editing and allows retrying', async () => {
    vi.mocked(fetchLocales).mockRejectedValue(new Error('Locale catalog unavailable'));
    renderPage();
    await chooseRepository();
    expect(await screen.findByRole('alert')).toHaveTextContent('Locale catalog unavailable');
    expect(localeButton()).toBeDisabled();
    expect(saveButton()).toBeDisabled();
    vi.mocked(fetchLocales).mockResolvedValue(
      ['en', 'fr', 'fr-CA', 'ja'].map((bcp47Tag) => ({ bcp47Tag })),
    );
    await userEvent.click(screen.getByRole('button', { name: 'Retry locales' }));
    await waitFor(() => expect(localeButton()).toBeEnabled());
    expect(updateRepositoryTargetLocaleOverride).not.toHaveBeenCalled();
  });

  it('confirms a dirty repository switch and never carries the old draft to another repository', async () => {
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
    await loadedPage();
    await userEvent.click(localeButton());
    await userEvent.click(japanese());
    await userEvent.click(localeButton());
    await chooseRepository('Second repository');
    expect(confirm).toHaveBeenCalledOnce();
    expect(repositoryButton()).toHaveTextContent('First repository');
    expect(fetchRepositoryTargetLocales).not.toHaveBeenCalledWith(8);
    await userEvent.click(localeButton());
    expect(japanese()).toBeChecked();
    await userEvent.click(localeButton());
    confirm.mockReturnValue(true);
    await chooseRepository('Second repository');
    await waitFor(() => expect(localeButton()).toBeEnabled());
    expect(saveButton()).toBeDisabled();
    await userEvent.click(localeButton());
    expect(french()).not.toBeChecked();
    expect(japanese()).toBeChecked();
    await userEvent.click(french());
    await userEvent.click(localeButton());
    await userEvent.click(saveButton());
    await waitFor(() => expect(saveButton()).toBeDisabled());
    expect(vi.mocked(updateRepositoryTargetLocaleOverride).mock.calls[0]).toEqual([
      8,
      ['ja', 'fr'],
    ]);
  });

  it('keeps a new context edit made while target locales are saving', async () => {
    let finishSave!: (settings: RepositoryTargetLocales) => void;
    vi.mocked(updateRepositoryTargetLocaleOverride).mockReturnValue(
      new Promise((resolve) => {
        finishSave = resolve;
      }),
    );
    await loadedPage();
    await userEvent.click(localeButton());
    await userEvent.click(japanese());
    await userEvent.click(localeButton());
    await userEvent.click(saveButton());
    expect(repositoryButton()).toBeDisabled();
    expect(localeButton()).toBeDisabled();
    await chooseContext('Same asset');
    expect(saveButton()).toBeDisabled();
    act(() => {
      finishSave(targetSettings(['fr', 'fr-CA', 'ja']));
    });
    await waitFor(() => expect(repositoryButton()).toBeEnabled());
    expect(contextButton()).toHaveTextContent('Same asset');
    expect(saveButton()).toBeEnabled();
    expect(updateRepositoryTranslationContext).not.toHaveBeenCalled();
  });

  it('preserves a draft when saved data refreshes, and resets to the latest saved list', async () => {
    const queryClient = await loadedPage();
    await userEvent.click(localeButton());
    await userEvent.click(japanese());
    act(() => {
      queryClient.setQueryData(['repository-target-locales', 7], targetSettings(['fr']));
    });
    expect(canadianFrench()).toBeChecked();
    expect(japanese()).toBeChecked();
    await userEvent.click(localeButton());
    await userEvent.click(screen.getByRole('button', { name: 'Discard changes' }));
    await userEvent.click(localeButton());
    expect(french()).toBeChecked();
    expect(canadianFrench()).not.toBeChecked();
    expect(japanese()).not.toBeChecked();
  });

  it('preserves an existing context override on a server that only supports explicit modes', async () => {
    vi.mocked(fetchRepositoryTranslationContext).mockResolvedValueOnce({
      ...defaultContext,
      recommendationMode: 'AUTO',
      defaultRecommendationMode: undefined,
      effectiveRecommendationMode: undefined,
      overrideMode: 'NONE',
      effectiveRelatedStringsType: 'NONE',
    });
    await loadedPage();
    expect(modeButton()).toHaveTextContent('Auto');
    await userEvent.click(modeButton());
    expect(within(screen.getByRole('menu')).queryByText(/Use global/)).not.toBeInTheDocument();
    await userEvent.keyboard('{Escape}');
    expect(screen.getByText(/Repository context override:/)).toHaveTextContent(
      'No related strings',
    );
    expect(screen.queryByRole('button', { name: 'Translation prompt' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Clear context override' }));
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositoryTranslationContext).toHaveBeenCalledWith(7, {
      recommendationMode: 'AUTO',
      overrideMode: null,
      configuredTranslateType: null,
      configuredRelatedStringsType: null,
    });
    expect(screen.queryByText(/Repository context override:/)).not.toBeInTheDocument();
  });

  it('distinguishes inherited Manual from explicit Auto and uses the saved mode for check status', async () => {
    const inherited: RepositoryTranslationContext = {
      ...defaultContext,
      defaultRecommendationMode: 'MANUAL',
      effectiveRecommendationMode: 'MANUAL',
    };
    vi.mocked(fetchRepositoryTranslationContext).mockResolvedValue(inherited);
    vi.mocked(updateRepositoryTranslationContext).mockImplementation((_id, update) =>
      Promise.resolve({
        ...inherited,
        ...update,
        effectiveRecommendationMode:
          update.recommendationMode === 'INHERIT' ? 'MANUAL' : update.recommendationMode,
      }),
    );
    await loadedPage();
    expect(modeButton()).toHaveTextContent('Use global (Manual)');
    expect(screen.queryByRole('button', { name: 'Translation prompt' })).not.toBeInTheDocument();
    expect(screen.queryByText(/No assessment saved yet/)).not.toBeInTheDocument();
    await chooseMode('Auto');
    expect(screen.queryByText(/No assessment saved yet/)).not.toBeInTheDocument();
    await userEvent.click(saveButton());
    await screen.findByText(/No assessment saved yet/);
    expect(modeButton()).toHaveTextContent(/^Auto$/);
    const defaults = {
      overrideMode: null,
      configuredTranslateType: null,
      configuredRelatedStringsType: null,
    };
    expect(updateRepositoryTranslationContext).toHaveBeenLastCalledWith(7, {
      ...defaults,
      recommendationMode: 'AUTO',
    });
    await chooseMode('Use global (Manual)');
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositoryTranslationContext).toHaveBeenLastCalledWith(7, {
      ...defaults,
      recommendationMode: 'INHERIT',
    });
    expect(screen.queryByText(/No assessment saved yet/)).not.toBeInTheDocument();
  });

  it('retains a context override when an inheriting repository pins Auto', async () => {
    vi.mocked(fetchRepositoryTranslationContext).mockResolvedValueOnce({
      ...defaultContext,
      overrideMode: 'NONE',
      effectiveRelatedStringsType: 'NONE',
    });
    await loadedPage();
    expect(modeButton()).toHaveTextContent('Use global (Auto)');
    expect(screen.getByText(/Repository context override:/)).toHaveTextContent(
      'No related strings',
    );
    await chooseMode('Auto');
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositoryTranslationContext).toHaveBeenCalledWith(7, {
      recommendationMode: 'AUTO',
      overrideMode: 'NONE',
      configuredTranslateType: null,
      configuredRelatedStringsType: null,
    });
  });

  it('saves a hint after a failed save, then pins the same pair in Manual and returns to Auto', async () => {
    const saved = {
      ...defaultContext,
      recommendationStatus: 'CONFIDENT' as const,
      recommendedTranslateType: 'TARGET_ONLY_DOCUMENT_V1',
      recommendedRelatedStringsType: 'ASSET' as const,
      effectiveTranslateType: 'TARGET_ONLY_DOCUMENT_V1',
      effectiveRelatedStringsType: 'ASSET' as const,
    };
    vi.mocked(fetchRepositoryTranslationContext).mockResolvedValue(saved);
    vi.mocked(updateRepositoryTranslationContext).mockRejectedValueOnce(
      new Error('Settings unavailable'),
    );
    const client = await loadedPage();
    expect(screen.getByText(/Last recommendation:/)).toHaveTextContent(
      'Document context (v1) with Same asset',
    );
    await chooseMode('Auto with a hint');
    const prompt = screen.getByRole('button', { name: 'Translation prompt' });
    expect(prompt).toHaveTextContent('Document context (v1)');
    expect(contextButton()).toHaveTextContent('Same asset');
    await userEvent.click(prompt);
    await userEvent.click(within(screen.getByRole('menu')).getByText('Text units (v1)'));
    await chooseContext('No related strings');
    act(() => {
      client.setQueryData(['repository-translation-context', 7], {
        ...saved,
        recommendationStatus: 'INCONCLUSIVE',
      });
    });
    expect(
      await screen.findByText(/The last check found no clear recommendation/),
    ).toBeInTheDocument();
    await userEvent.click(saveButton());
    await screen.findByText(/Could not save AI translation/i);
    expect(modeButton()).toHaveTextContent('Auto with a hint');
    expect(contextButton()).toHaveTextContent('No related strings');
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositoryTranslationContext).toHaveBeenLastCalledWith(7, {
      ...manualSettings('NONE'),
      recommendationMode: 'AUTO_WITH_HINT',
    });
    await chooseMode('Manual');
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositoryTranslationContext).toHaveBeenLastCalledWith(7, manualSettings('NONE'));
    await chooseMode('Auto');
    expect(screen.queryByRole('button', { name: 'Translation prompt' })).not.toBeInTheDocument();
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositoryTranslationContext).toHaveBeenLastCalledWith(7, {
      recommendationMode: 'AUTO',
      overrideMode: null,
      configuredTranslateType: null,
      configuredRelatedStringsType: null,
    });
  });

  it('keeps target and generation controls usable when context loading fails, then retries', async () => {
    vi.mocked(fetchRepositoryTranslationContext).mockRejectedValueOnce(
      new Error('Context unavailable'),
    );
    await loadedPage();
    expect(await screen.findByRole('alert')).toHaveTextContent('Context unavailable');
    expect(modeButton()).toBeDisabled();
    expect(localeButton()).toBeEnabled();
    expect(exclusionsButton()).toBeEnabled();
    await userEvent.click(screen.getByRole('button', { name: 'Retry context' }));
    await waitFor(() => expect(modeButton()).toBeEnabled());
    expect(updateRepositoryTranslationContext).not.toHaveBeenCalled();
  });

  it('saves a replacement exclusion list, allowing globally excluded locales and retaining non-target tags', async () => {
    vi.mocked(fetchRepositoryGenerationExclusions).mockResolvedValue(
      generationSettings(['ja', 'pt']),
    );
    await loadedPage();
    const effective = screen.getByRole('group', { name: 'Effective generation exclusions' });
    expect(effective).toHaveTextContent('ja, pt');
    expect(screen.getByRole('group', { name: 'Global generation exclusions' })).toHaveTextContent(
      'en, ja',
    );
    await userEvent.click(exclusionsButton());
    expect(screen.getByRole('checkbox', { name: /^English\s*en\b/ })).not.toBeChecked();
    expect(japanese()).toBeChecked();
    expect(screen.getByRole('checkbox', { name: /Portuguese\s*pt\b/ })).toBeChecked();
    await userEvent.click(french());
    await userEvent.click(exclusionsButton());
    expect(effective).toHaveTextContent('Effective exclusions after saving');
    expect(effective).toHaveTextContent('fr, ja, pt');
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositoryGenerationExclusionOverride).toHaveBeenLastCalledWith(7, [
      'ja',
      'pt',
      'fr',
    ]);
    expect(updateRepositoryTargetLocaleOverride).not.toHaveBeenCalled();
    expect(updateRepositoryTranslationContext).not.toHaveBeenCalled();
    await userEvent.click(exclusionsButton());
    await userEvent.click(screen.getByRole('button', { name: 'Clear' }));
    await userEvent.click(exclusionsButton());
    await userEvent.click(saveButton());
    await waitFor(() =>
      expect(updateRepositoryGenerationExclusionOverride).toHaveBeenLastCalledWith(7, []),
    );
    expect(effective).toHaveTextContent('None');
    expect(generationModeButton()).toHaveTextContent('Override exclusions');
  });

  it('does not present an effective exclusion list when generation settings fail to load', async () => {
    vi.mocked(fetchRepositoryGenerationExclusions).mockRejectedValueOnce(
      new Error('Generation settings unavailable'),
    );
    await loadedPage();
    expect(await screen.findByRole('alert')).toHaveTextContent('Generation settings unavailable');
    expect(
      screen.getByRole('group', { name: 'Effective generation exclusions' }),
    ).toHaveTextContent('Unavailable until generation settings load.');
    expect(localeButton()).toBeEnabled();
    expect(modeButton()).toBeEnabled();
    await userEvent.click(screen.getByRole('button', { name: 'Retry generation exclusions' }));
    await waitFor(() =>
      expect(
        screen.getByRole('group', { name: 'Effective generation exclusions' }),
      ).toHaveTextContent('fr'),
    );
  });

  it('inherits generation exclusions, seeds a complete override including the source, and restores inheritance with null', async () => {
    vi.mocked(fetchRepositoryGenerationExclusions).mockResolvedValue(generationSettings(null));
    await loadedPage();
    await waitFor(() => expect(generationModeButton()).toBeEnabled());
    expect(generationModeButton()).toHaveTextContent('Use global exclusions');
    expect(exclusionsButton()).toBeDisabled();
    const effective = screen.getByRole('group', { name: 'Effective generation exclusions' });
    expect(effective).toHaveTextContent('en, ja');
    await chooseGenerationMode('Override exclusions');
    await userEvent.click(exclusionsButton());
    expect(japanese()).toBeChecked();
    expect(screen.getByRole('checkbox', { name: /^English\s*en\b/ })).toBeChecked();
    await userEvent.click(screen.getByRole('button', { name: 'Clear' }));
    await userEvent.click(exclusionsButton());
    await userEvent.click(saveButton());
    await waitFor(() =>
      expect(updateRepositoryGenerationExclusionOverride).toHaveBeenLastCalledWith(7, []),
    );
    expect(effective).toHaveTextContent('None');
    await chooseGenerationMode('Use global exclusions');
    await userEvent.click(saveButton());
    await waitFor(() =>
      expect(updateRepositoryGenerationExclusionOverride).toHaveBeenLastCalledWith(7, null),
    );
    expect(effective).toHaveTextContent('en, ja');
    expect(exclusionsButton()).toBeDisabled();
  });

  it('refreshes inherited exclusions while preserving an explicit draft until reset', async () => {
    vi.mocked(fetchRepositoryGenerationExclusions).mockResolvedValue(generationSettings(null));
    const queryClient = await loadedPage();
    await waitFor(() => expect(generationModeButton()).toBeEnabled());
    act(() => {
      queryClient.setQueryData(
        ['repository-generation-excluded-locales', 7],
        generationSettings(null, ['fr']),
      );
    });
    await waitFor(() =>
      expect(
        screen.getByRole('group', { name: 'Effective generation exclusions' }),
      ).toHaveTextContent('fr'),
    );
    expect(saveButton()).toBeDisabled();
    await chooseGenerationMode('Override exclusions');
    await userEvent.click(exclusionsButton());
    await userEvent.click(japanese());
    await userEvent.click(exclusionsButton());
    await chooseGenerationMode('Use global exclusions');
    await chooseGenerationMode('Override exclusions');
    act(() => {
      queryClient.setQueryData(
        ['repository-generation-excluded-locales', 7],
        generationSettings(null, ['fr-CA']),
      );
    });
    await userEvent.click(exclusionsButton());
    expect(french()).toBeChecked();
    expect(japanese()).toBeChecked();
    expect(canadianFrench()).not.toBeChecked();
    await userEvent.click(exclusionsButton());
    await userEvent.click(screen.getByRole('button', { name: 'Discard changes' }));
    expect(generationModeButton()).toHaveTextContent('Use global exclusions');
    expect(exclusionsButton()).toBeDisabled();
    expect(
      screen.getByRole('group', { name: 'Effective generation exclusions' }),
    ).toHaveTextContent('fr-CA');
    expect(updateRepositoryGenerationExclusionOverride).not.toHaveBeenCalled();
  });

  it.each(['context', 'generation'])(
    'guards repository switching for a dirty %s section',
    async (section) => {
      const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
      await loadedPage();
      if (section === 'context') {
        await chooseContext('Same asset');
      } else {
        await userEvent.click(exclusionsButton());
        await userEvent.click(japanese());
        await userEvent.click(exclusionsButton());
      }
      await chooseRepository('Second repository');
      expect(confirm).toHaveBeenCalledOnce();
      expect(repositoryButton()).toHaveTextContent('First repository');
      confirm.mockReturnValue(true);
      await chooseRepository('Second repository');
      await waitFor(() => expect(modeButton()).toBeEnabled());
      expect(modeButton()).toHaveTextContent('Auto');
      expect(saveButton()).toBeDisabled();
    },
  );

  it('saves changed sections together and retries only the failed draft', async () => {
    vi.mocked(updateRepositoryTranslationContext).mockRejectedValueOnce(new Error('Save failed'));
    await loadedPage();
    await chooseLocaleMode('Use global locales');
    await chooseContext('Shared ID prefix within this asset');
    await userEvent.click(saveButton());
    const alert = await screen.findByText(/Could not save ai translation/i);
    expect(alert).toHaveTextContent('Save failed');
    expect(alert).toHaveTextContent('Translation locales saved.');
    expect(updateRepositoryTargetLocaleOverride).toHaveBeenCalledWith(7, null);
    expect(contextButton()).toHaveTextContent('Shared ID prefix within this asset');
    await userEvent.click(saveButton());
    await screen.findByText('Changes saved');
    expect(updateRepositoryTranslationContext).toHaveBeenCalledTimes(2);
    expect(updateRepositoryTranslationContext).toHaveBeenLastCalledWith(
      7,
      manualSettings('ID_PREFIX'),
    );
    expect(updateRepositoryTargetLocaleOverride).toHaveBeenCalledOnce();
    expect(updateRepositoryGenerationExclusionOverride).not.toHaveBeenCalled();
  });

  it.each(['ROLE_PM', 'ROLE_TRANSLATOR', 'ROLE_USER'])(
    'redirects %s before fetching configuration or catalogs',
    async (role) => {
      currentRole = role;
      renderPage();
      await screen.findByRole('heading', { name: 'My settings destination' });
      expect(fetchRepositories).not.toHaveBeenCalled();
      expect(fetchLocales).not.toHaveBeenCalled();
      expect(fetchRepositoryTargetLocales).not.toHaveBeenCalled();
      expect(fetchRepositoryTranslationContext).not.toHaveBeenCalled();
      expect(fetchRepositoryGenerationExclusions).not.toHaveBeenCalled();
      expect(updateRepositoryTargetLocaleOverride).not.toHaveBeenCalled();
    },
  );
});
