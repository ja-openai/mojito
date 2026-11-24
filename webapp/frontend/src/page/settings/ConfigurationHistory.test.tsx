import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ComponentProps } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type * as ConfigurationHistoryApi from '../../api/configuration-history';
import {
  fetchConfigurationHistory,
  fetchIntegrityConfigurationHistory,
} from '../../api/configuration-history';
import { ConfigurationHistory, IntegrityConfigurationHistory } from './ConfigurationHistory';

vi.mock('../../api/configuration-history', async (importOriginal) => ({
  ...(await importOriginal<typeof ConfigurationHistoryApi>()),
  fetchConfigurationHistory: vi.fn(),
  fetchIntegrityConfigurationHistory: vi.fn(),
}));

const entry = {
  id: 20,
  createdDate: '2026-01-10T12:00:00Z',
  createdBy: 'admin@example.com',
  action: 'SETTINGS_UPDATED',
  before: { targetLocaleTags: ['fr'], contextMode: null, generationExcludedLocaleTags: null },
  after: { targetLocaleTags: null, contextMode: 'NONE', generationExcludedLocaleTags: [] },
};

type Props = ComponentProps<typeof ConfigurationHistory>;
function renderHistory(props: Partial<Props> = {}) {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const onRestore = vi.fn();
  const baseProps: Props = {
    repositoryId: 7,
    currentValues: {
      targetLocaleTags: ['ja'],
      contextMode: 'ASSET',
      generationExcludedLocaleTags: ['en'],
    },
    onRestore,
    ...props,
  };
  const content = (next: Partial<Props>) => (
    <QueryClientProvider client={queryClient}>
      <ConfigurationHistory {...baseProps} {...next} />
    </QueryClientProvider>
  );
  const view = render(content({}));
  return { onRestore, rerenderHistory: (next: Partial<Props>) => view.rerender(content(next)) };
}
async function openHistory() {
  await userEvent.click(screen.getByRole('button', { name: 'View history' }));
  return screen.findByRole('dialog', { name: 'Configuration history' });
}

describe('ConfigurationHistory', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    vi.mocked(fetchConfigurationHistory).mockResolvedValue({ items: [entry], nextBeforeId: null });
  });
  afterEach(() => vi.unstubAllGlobals());

  it('loads lazily, presents readable diff columns, and returns focus after Escape', async () => {
    renderHistory();
    expect(fetchConfigurationHistory).not.toHaveBeenCalled();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await openHistory();
    expect(await screen.findByText('Repository settings updated')).toBeInTheDocument();
    expect(fetchConfigurationHistory).toHaveBeenCalledWith(7, undefined);
    expect(screen.getByText(/admin@example.com/)).toBeInTheDocument();
    expect(document.querySelector('time')).toHaveAttribute('dateTime', entry.createdDate);
    const table = screen.getByRole('table', { name: 'Configuration changes' });
    expect(within(table).getByRole('columnheader', { name: 'Before' })).toBeInTheDocument();
    expect(within(table).getByRole('columnheader', { name: 'After' })).toBeInTheDocument();
    expect(within(table).getAllByRole('row')[1]).toHaveTextContent(
      'Translation locale overridefrUse global locales',
    );
    expect(within(table).getAllByRole('row')[2]).toHaveTextContent(
      'Translation contextUse server defaultNo related strings',
    );
    expect(within(table).getAllByRole('row')[3]).toHaveTextContent(
      'Generation exclusion overrideUse global exclusionsNone',
    );
    expect(screen.getByRole('button', { name: 'Close history' })).toHaveFocus();
    await userEvent.keyboard('{Escape}');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'View history' })).toHaveFocus();
  });

  it('traps keyboard focus within the modal and closes with its Close button', async () => {
    renderHistory();
    await openHistory();
    await screen.findByRole('button', { name: 'Restore previous values' });
    await userEvent.tab({ shift: true });
    expect(screen.getByRole('button', { name: 'Restore previous values' })).toHaveFocus();
    await userEvent.tab();
    expect(screen.getByRole('button', { name: 'Close history' })).toHaveFocus();
    await userEvent.click(screen.getByRole('button', { name: 'Close history' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'View history' })).toHaveFocus();
  });

  it('reviews current draft against previous values and only fills the draft after confirmation', async () => {
    const network = vi.fn();
    vi.stubGlobal('fetch', network);
    vi.mocked(fetchConfigurationHistory).mockResolvedValue({
      items: [
        {
          ...entry,
          action: 'TRANSLATION_CONTEXT_UPDATED',
          before: { contextMode: null },
          after: { contextMode: 'NONE' },
        },
      ],
      nextBeforeId: null,
    });
    const { onRestore } = renderHistory({ hasUnsavedChanges: true });
    await openHistory();
    await userEvent.click(await screen.findByRole('button', { name: 'Restore previous values' }));
    expect(screen.getAllByRole('dialog')).toHaveLength(1);
    expect(screen.getByRole('heading', { name: 'Review previous values' })).toHaveFocus();
    const preview = screen.getByRole('table', { name: 'Restore preview' });
    expect(
      within(preview).getByRole('columnheader', { name: 'Current draft' }),
    ).toBeInTheDocument();
    expect(
      within(preview).getByRole('columnheader', { name: 'Restored values' }),
    ).toBeInTheDocument();
    expect(within(preview).getAllByRole('row')[1]).toHaveTextContent(
      'Translation contextSame assetUse server default',
    );
    expect(within(preview).getAllByRole('row')).toHaveLength(2);
    expect(
      screen.getByText('These values will fill your draft. Save changes to apply them.'),
    ).toBeInTheDocument();
    expect(screen.getByText(/Restored inheritance uses the current defaults/)).toBeInTheDocument();
    expect(
      screen.getByText(/Matching fields in your unsaved draft will be replaced/),
    ).toHaveTextContent('Other draft fields will be preserved.');
    expect(onRestore).not.toHaveBeenCalled();
    expect(network).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole('button', { name: 'Use these values' }));
    expect(onRestore).toHaveBeenCalledExactlyOnceWith({ contextMode: null });
    expect(network).not.toHaveBeenCalled();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'View history' })).toHaveFocus();
  });

  it('can leave the restore review without changing the draft', async () => {
    const { onRestore } = renderHistory();
    await openHistory();
    await userEvent.click(await screen.findByRole('button', { name: 'Restore previous values' }));
    await userEvent.click(screen.getByRole('button', { name: 'Back to history' }));
    expect(screen.queryByRole('table', { name: 'Restore preview' })).not.toBeInTheDocument();
    expect(screen.getByRole('table', { name: 'Configuration changes' })).toBeInTheDocument();
    expect(onRestore).not.toHaveBeenCalled();
  });

  it('disables restore while parent settings load or save, including an already open preview', async () => {
    const { onRestore, rerenderHistory } = renderHistory({ restoreDisabled: true });
    await openHistory();
    expect(await screen.findByRole('button', { name: 'Restore previous values' })).toBeDisabled();
    rerenderHistory({ restoreDisabled: false });
    await userEvent.click(screen.getByRole('button', { name: 'Restore previous values' }));
    rerenderHistory({ restoreDisabled: true });
    expect(screen.getByRole('button', { name: 'Use these values' })).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: 'Use these values' }));
    expect(onRestore).not.toHaveBeenCalled();
  });

  it('shows why bulk summaries cannot be restored and keeps repository names out of the diff table', async () => {
    vi.mocked(fetchConfigurationHistory).mockResolvedValue({
      items: [
        {
          ...entry,
          action: 'GLOBAL_LOCALES_APPLIED',
          before: { targetLocaleTags: ['fr'], repositoryIds: [] },
          after: { targetLocaleTags: ['fr'], repositoryIds: [7, 8] },
        },
      ],
      nextBeforeId: null,
    });
    renderHistory({
      repositoryId: undefined,
      currentValues: { targetLocaleTags: ['fr'] },
      repositoryNames: new Map([[7, 'Website']]),
    });
    await openHistory();
    await screen.findByText('Global translation locales applied');
    expect(screen.getByText('Affected repositories: Website, Repository #8')).toBeInTheDocument();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
    expect(
      screen.queryByRole('button', { name: 'Restore previous values' }),
    ).not.toBeInTheDocument();
    expect(screen.getByText(/repository.*history/i)).toBeInTheDocument();
  });

  it('restores an empty global list and labels its diff as global locales', async () => {
    vi.mocked(fetchConfigurationHistory).mockResolvedValue({
      items: [
        {
          ...entry,
          action: 'GLOBAL_LOCALES_UPDATED',
          before: { targetLocaleTags: [] },
          after: { targetLocaleTags: ['fr'] },
        },
      ],
      nextBeforeId: null,
    });
    const { onRestore } = renderHistory({
      repositoryId: undefined,
      currentValues: { targetLocaleTags: ['fr', 'ja'] },
    });
    await openHistory();
    const table = await screen.findByRole('table', { name: 'Configuration changes' });
    expect(within(table).getAllByRole('row')[1]).toHaveTextContent(
      'Global translation localesNonefr',
    );
    await userEvent.click(screen.getByRole('button', { name: 'Restore previous values' }));
    const preview = screen.getByRole('table', { name: 'Restore preview' });
    expect(within(preview).getAllByRole('row')[1]).toHaveTextContent(
      'Global translation localesfr, jaNone',
    );
    await userEvent.click(screen.getByRole('button', { name: 'Use these values' }));
    expect(onRestore).toHaveBeenCalledExactlyOnceWith({ targetLocaleTags: [] });
  });

  it('keeps loaded events on pagination error and retries the same cursor', async () => {
    vi.mocked(fetchConfigurationHistory)
      .mockResolvedValueOnce({ items: [entry], nextBeforeId: 20 })
      .mockRejectedValueOnce(new Error('Older events unavailable'))
      .mockResolvedValueOnce({
        items: [{ ...entry, id: 19, createdBy: null }],
        nextBeforeId: null,
      });
    renderHistory();
    await openHistory();
    await screen.findByText('Repository settings updated');
    await userEvent.click(screen.getByRole('button', { name: 'Load more' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Older events unavailable');
    expect(screen.getByText('Repository settings updated')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Retry history' }));
    await waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument());
    expect(screen.getByText(/^System/)).toBeInTheDocument();
    expect(vi.mocked(fetchConfigurationHistory).mock.calls).toEqual([
      [7, undefined],
      [7, 20],
      [7, 20],
    ]);
    expect(screen.queryByRole('button', { name: 'Load more' })).not.toBeInTheDocument();
  });

  it('explains the history boundary and empty state after retrying an initial failure', async () => {
    vi.mocked(fetchConfigurationHistory)
      .mockRejectedValueOnce(new Error('Offline'))
      .mockResolvedValueOnce({ items: [], nextBeforeId: null });
    renderHistory();
    await openHistory();
    expect(await screen.findByRole('alert')).toHaveTextContent('Offline');
    await userEvent.click(screen.getByRole('button', { name: 'Retry history' }));
    expect(await screen.findByText('No configuration changes recorded yet.')).toBeInTheDocument();
    expect(screen.getByText(/Earlier changes are not available/)).toBeInTheDocument();
  });

  it('shows loading only after opening and remains closable before history arrives', async () => {
    vi.mocked(fetchConfigurationHistory).mockReturnValue(new Promise(() => {}));
    renderHistory();
    expect(fetchConfigurationHistory).not.toHaveBeenCalled();
    await openHistory();
    expect(screen.getByText('Loading history…')).toBeInTheDocument();
    expect(
      screen.queryByRole('button', { name: 'Restore previous values' }),
    ).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Close history' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('explains an invalid history entry without displaying its unknown context code', async () => {
    vi.mocked(fetchConfigurationHistory).mockResolvedValue({
      items: [
        { ...entry, before: { contextMode: 'UNKNOWN_CONTEXT' }, after: { contextMode: 'NONE' } },
      ],
      nextBeforeId: null,
    });
    renderHistory();
    await openHistory();
    expect(
      await screen.findByText('This entry contains an invalid translation context mode.'),
    ).toBeInTheDocument();
    expect(screen.queryByText('UNKNOWN_CONTEXT')).not.toBeInTheDocument();
    expect(screen.getByRole('cell', { name: 'Unavailable' })).toBeInTheDocument();
    expect(
      screen.queryByRole('button', { name: 'Restore previous values' }),
    ).not.toBeInTheDocument();
  });

  it('shows historical configuration names and previews restoring the current linked configuration', async () => {
    vi.mocked(fetchConfigurationHistory).mockResolvedValue({
      items: [
        {
          ...entry,
          before: {
            integrityCheckerConfigurationId: 3,
            integrityCheckerConfigurationName: 'old-name',
          },
          after: { integrityCheckerConfigurationId: null, integrityCheckerConfigurationName: null },
        },
      ],
      nextBeforeId: null,
    });
    const { onRestore } = renderHistory({
      currentValues: { integrityCheckers: { configurationId: null } },
      configurationNames: new Map([[3, 'renamed-configuration']]),
    });
    await openHistory();
    expect(await screen.findByRole('cell', { name: 'old-name' })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Restore previous values' }));
    expect(screen.getByRole('cell', { name: 'renamed-configuration' })).toBeInTheDocument();
    expect(screen.getByText(/uses its current rules/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Use these values' }));
    expect(onRestore).toHaveBeenCalledExactlyOnceWith({
      integrityCheckers: { configurationId: 3 },
    });
  });

  it('loads named configuration history separately and stages a rule restore without a save', async () => {
    const rules = [{ assetExtension: 'json', integrityCheckerType: 'FORMATJS' }];
    vi.mocked(fetchIntegrityConfigurationHistory).mockResolvedValue({
      items: [
        {
          ...entry,
          action: 'INTEGRITY_CONFIGURATION_UPDATED',
          before: { name: 'web-config', rules },
          after: { name: 'web-config', rules: [] },
        },
      ],
      nextBeforeId: null,
    });
    const onRestore = vi.fn();
    render(
      <QueryClientProvider
        client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
      >
        <IntegrityConfigurationHistory
          configurationId={4}
          currentValues={{ name: 'draft-name', rules: [] }}
          onRestore={onRestore}
          hasUnsavedChanges
        />
      </QueryClientProvider>,
    );
    expect(fetchIntegrityConfigurationHistory).not.toHaveBeenCalled();
    await openHistory();
    expect(await screen.findByRole('cell', { name: 'json: FORMATJS' })).toBeInTheDocument();
    expect(fetchIntegrityConfigurationHistory).toHaveBeenCalledWith(4, undefined);
    expect(fetchConfigurationHistory).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole('button', { name: 'Restore previous values' }));
    expect(screen.getByText(/every repository currently using/)).toBeInTheDocument();
    expect(onRestore).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole('button', { name: 'Use these values' }));
    expect(onRestore).toHaveBeenCalledExactlyOnceWith({ rules });
  });
});
