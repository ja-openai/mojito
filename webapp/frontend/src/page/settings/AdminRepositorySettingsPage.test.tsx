import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import {
  fetchRepositoryGenerationExclusions,
  updateRepositoryGenerationExclusionOverride,
} from '../../api/generation-settings';
import { fetchLocales } from '../../api/locales';
import { fetchRepositories } from '../../api/repositories';
import {
  fetchRepositoryTargetLocales,
  fetchRepositoryTranslationContext,
  type RepositoryTargetLocales,
  type RepositoryTranslationContext,
  updateRepositoryTargetLocaleOverride,
  updateRepositoryTranslationContext,
} from '../../api/repository-settings';
import { AdminRepositorySettingsPage } from './AdminRepositorySettingsPage';

let currentRole = 'ROLE_ADMIN';
vi.mock('../../hooks/useUser', () => ({ useUser: () => ({ role: currentRole }) }));
vi.mock('../../api/locales', () => ({ fetchLocales: vi.fn() }));
vi.mock('../../api/repositories', () => ({ fetchRepositories: vi.fn() }));
vi.mock('../../api/repository-settings', () => ({
  fetchRepositoryTargetLocales: vi.fn(),
  updateRepositoryTargetLocaleOverride: vi.fn(),
  fetchRepositoryTranslationContext: vi.fn(),
  updateRepositoryTranslationContext: vi.fn(),
}));

vi.mock('../../api/generation-settings', () => ({
  fetchRepositoryGenerationExclusions: vi.fn(),
  updateRepositoryGenerationExclusionOverride: vi.fn(),
}));
const defaultContext: RepositoryTranslationContext = {
  overrideMode: null,
  fallbackMode: 'USAGES',
  fallbackSource: 'DEFAULT',
  effectiveMode: 'USAGES',
  effectiveSource: 'DEFAULT',
};
const contextButton = () => screen.getByRole('button', { name: 'Translation context' });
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
  await waitFor(() => expect(contextButton()).toBeEnabled());
  await userEvent.click(contextButton());
  await userEvent.click(screen.getByRole('button', { name }));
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

async function chooseRepository(name = 'First repository') {
  await waitFor(() => expect(repositoryButton()).toBeEnabled());
  await userEvent.click(repositoryButton());
  await userEvent.click(screen.getByRole('button', { name }));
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
    vi.mocked(fetchRepositoryTranslationContext).mockResolvedValue(defaultContext);
    vi.mocked(updateRepositoryTranslationContext).mockImplementation((_id, overrideMode) =>
      Promise.resolve({
        ...defaultContext,
        overrideMode,
        effectiveMode: overrideMode ?? 'USAGES',
        effectiveSource: overrideMode === null ? 'DEFAULT' : 'REPOSITORY',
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

  it('supports clearing all targets and resetting an unsaved draft', async () => {
    await loadedPage();
    await userEvent.click(localeButton());
    await userEvent.click(screen.getByRole('button', { name: 'Clear' }));
    await userEvent.click(localeButton());
    await userEvent.click(screen.getByRole('button', { name: 'Reset draft' }));
    expect(saveButton()).toBeDisabled();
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
    expect(screen.getByRole('link', { name: 'Edit global translation locales' })).toHaveAttribute(
      'href',
      '/settings/system/translation-locales',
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
    await userEvent.click(screen.getByRole('button', { name: 'Reset draft' }));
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

  it('prevents repository switching while saving', async () => {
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
    act(() => {
      finishSave(targetSettings(['fr', 'fr-CA', 'ja']));
    });
    await waitFor(() => expect(repositoryButton()).toBeEnabled());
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
    await userEvent.click(screen.getByRole('button', { name: 'Reset draft' }));
    await userEvent.click(localeButton());
    expect(french()).toBeChecked();
    expect(canadianFrench()).not.toBeChecked();
    expect(japanese()).not.toBeChecked();
  });

  it('saves context independently and distinguishes server inheritance from explicit NONE', async () => {
    vi.mocked(fetchRepositoryTranslationContext).mockResolvedValue({
      ...defaultContext,
      fallbackMode: 'ASSET',
      fallbackSource: 'DEPLOYMENT',
      effectiveMode: 'ASSET',
      effectiveSource: 'DEPLOYMENT',
    });
    await loadedPage();
    expect(contextButton()).toHaveTextContent('Use server default');
    expect(screen.getByText(/Effective context:/)).toHaveTextContent(
      'Same asset (deployment configuration)',
    );
    await userEvent.click(localeButton());
    await userEvent.click(japanese());
    await userEvent.click(localeButton());
    await chooseContext('No related strings');
    expect(screen.getByText(/After saving:/)).toHaveTextContent(
      'No related strings (repository override)',
    );
    await userEvent.click(screen.getByRole('button', { name: 'Save context' }));
    await screen.findByText('Context saved.');
    expect(updateRepositoryTranslationContext).toHaveBeenLastCalledWith(7, 'NONE');
    expect(updateRepositoryTargetLocaleOverride).not.toHaveBeenCalled();
    expect(updateRepositoryGenerationExclusionOverride).not.toHaveBeenCalled();
    expect(saveButton()).toBeEnabled();
    await chooseContext('Use server default');
    await userEvent.click(screen.getByRole('button', { name: 'Save context' }));
    await waitFor(() =>
      expect(updateRepositoryTranslationContext).toHaveBeenLastCalledWith(7, null),
    );
  });

  it('keeps target and generation controls usable when context loading fails, then retries', async () => {
    vi.mocked(fetchRepositoryTranslationContext).mockRejectedValueOnce(
      new Error('Context unavailable'),
    );
    await loadedPage();
    expect(await screen.findByRole('alert')).toHaveTextContent('Context unavailable');
    expect(contextButton()).toBeDisabled();
    expect(localeButton()).toBeEnabled();
    expect(exclusionsButton()).toBeEnabled();
    await userEvent.click(screen.getByRole('button', { name: 'Retry context' }));
    await waitFor(() => expect(contextButton()).toBeEnabled());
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
    await userEvent.click(screen.getByRole('button', { name: 'Save exclusions' }));
    await screen.findByText('Exclusions saved.');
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
    await userEvent.click(screen.getByRole('button', { name: 'Save exclusions' }));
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
    expect(contextButton()).toBeEnabled();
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
    await userEvent.click(screen.getByRole('button', { name: 'Save exclusions' }));
    await waitFor(() =>
      expect(updateRepositoryGenerationExclusionOverride).toHaveBeenLastCalledWith(7, []),
    );
    expect(effective).toHaveTextContent('None');
    await chooseGenerationMode('Use global exclusions');
    await userEvent.click(screen.getByRole('button', { name: 'Save exclusions' }));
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
    expect(screen.getByRole('button', { name: 'Save exclusions' })).toBeDisabled();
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
    await userEvent.click(screen.getByRole('button', { name: 'Reset exclusions draft' }));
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
      await waitFor(() => expect(contextButton()).toBeEnabled());
      expect(contextButton()).toHaveTextContent('Use server default');
      expect(screen.getByRole('button', { name: 'Save exclusions' })).toBeDisabled();
    },
  );

  it('locks repository switching during a context save and retains a failed draft for retry', async () => {
    let rejectSave!: (error: Error) => void;
    vi.mocked(updateRepositoryTranslationContext).mockReturnValueOnce(
      new Promise((_resolve, reject) => {
        rejectSave = reject;
      }),
    );
    await loadedPage();
    await chooseContext('Shared ID prefix within this asset');
    await userEvent.click(screen.getByRole('button', { name: 'Save context' }));
    expect(repositoryButton()).toBeDisabled();
    expect(contextButton()).toBeDisabled();
    expect(localeButton()).toBeEnabled();
    act(() => rejectSave(new Error('Context save rejected')));
    expect(await screen.findByRole('alert')).toHaveTextContent('Context save rejected');
    expect(contextButton()).toHaveTextContent('Shared ID prefix within this asset');
    expect(repositoryButton()).toBeEnabled();
    await userEvent.click(screen.getByRole('button', { name: 'Save context' }));
    await screen.findByText('Context saved.');
    expect(updateRepositoryTranslationContext).toHaveBeenLastCalledWith(7, 'ID_PREFIX');
  });

  it('locks repository switching during a generation save and keeps a rejected draft for retry', async () => {
    let rejectSave!: (error: Error) => void;
    vi.mocked(updateRepositoryGenerationExclusionOverride).mockReturnValueOnce(
      new Promise((_resolve, reject) => {
        rejectSave = reject;
      }),
    );
    await loadedPage();
    await userEvent.click(exclusionsButton());
    await userEvent.click(japanese());
    await userEvent.click(exclusionsButton());
    await userEvent.click(screen.getByRole('button', { name: 'Save exclusions' }));
    expect(repositoryButton()).toBeDisabled();
    expect(exclusionsButton()).toBeDisabled();
    expect(contextButton()).toBeEnabled();
    act(() => rejectSave(new Error('Exclusion save rejected')));
    expect(await screen.findByRole('alert')).toHaveTextContent('Exclusion save rejected');
    expect(repositoryButton()).toBeEnabled();
    await userEvent.click(exclusionsButton());
    expect(japanese()).toBeChecked();
    await userEvent.click(exclusionsButton());
    await userEvent.click(screen.getByRole('button', { name: 'Save exclusions' }));
    await screen.findByText('Exclusions saved.');
    expect(updateRepositoryGenerationExclusionOverride).toHaveBeenLastCalledWith(7, ['fr', 'ja']);
  });

  it('preserves context and generation drafts across refreshes and resets them independently', async () => {
    const queryClient = await loadedPage();
    await chooseContext('No related strings');
    await userEvent.click(exclusionsButton());
    await userEvent.click(japanese());
    await userEvent.click(exclusionsButton());
    act(() => {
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
    await userEvent.click(screen.getByRole('button', { name: 'Reset context draft' }));
    expect(contextButton()).toHaveTextContent('Same asset');
    await userEvent.click(exclusionsButton());
    expect(french()).toBeChecked();
    expect(japanese()).toBeChecked();
    expect(canadianFrench()).not.toBeChecked();
    await userEvent.click(exclusionsButton());
    await userEvent.click(screen.getByRole('button', { name: 'Reset exclusions draft' }));
    await userEvent.click(exclusionsButton());
    expect(canadianFrench()).toBeChecked();
    expect(french()).not.toBeChecked();
    expect(japanese()).not.toBeChecked();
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
