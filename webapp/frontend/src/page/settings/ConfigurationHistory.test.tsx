import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, expect, it, vi } from 'vitest';

import type * as HistoryApi from '../../api/configuration-history';
import {
  type ConfigurationHistoryItem,
  fetchConfigurationHistory,
} from '../../api/configuration-history';
import { ConfigurationHistory } from './ConfigurationHistory';

vi.mock('../../api/configuration-history', async (load) => ({
  ...(await load<typeof HistoryApi>()),
  fetchConfigurationHistory: vi.fn(),
}));

const entry: ConfigurationHistoryItem = {
  id: 12,
  createdDate: '2026-01-10T12:00:00Z',
  before: { targetLocaleTags: ['fr'] },
  after: { targetLocaleTags: null },
};
beforeEach(() => vi.resetAllMocks());

function renderHistory() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <ConfigurationHistory
        scope={7}
        currentValues={{}}
        onRestore={vi.fn()}
        restoreDisabled={false}
      />
    </QueryClientProvider>,
  );
}

it('opens on demand, compares the override with inheritance, and returns focus on Escape', async () => {
  vi.mocked(fetchConfigurationHistory).mockResolvedValue({ items: [entry], nextBeforeId: null });
  renderHistory();
  expect(fetchConfigurationHistory).not.toHaveBeenCalled();
  const trigger = screen.getByRole('button', { name: 'View history' });
  await userEvent.click(trigger);
  const table = await screen.findByRole('table', { name: 'Configuration changes' });
  expect(within(table).getAllByRole('row')[1]).toHaveTextContent(
    'Translation locale overridefrUse global locales',
  );
  expect(screen.getByRole('heading', { name: 'Revision 12' })).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Close history' })).toHaveFocus();
  await userEvent.keyboard('{Escape}');
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  expect(trigger).toHaveFocus();
});

it('retains the first page and retries the same cursor when loading older events fails', async () => {
  vi.mocked(fetchConfigurationHistory)
    .mockResolvedValueOnce({ items: [entry], nextBeforeId: 12 })
    .mockRejectedValueOnce(new Error('Older events unavailable'))
    .mockResolvedValueOnce({ items: [{ ...entry, id: 11 }], nextBeforeId: null });
  renderHistory();
  await userEvent.click(screen.getByRole('button', { name: 'View history' }));
  await userEvent.click(await screen.findByRole('button', { name: 'Load more' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Older events unavailable');
  expect(screen.getByRole('heading', { name: 'Revision 12' })).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: 'Retry history' }));
  expect(await screen.findByRole('heading', { name: 'Revision 11' })).toBeInTheDocument();
  expect(vi.mocked(fetchConfigurationHistory).mock.calls).toEqual([
    [7, undefined],
    [7, 12],
    [7, 12],
  ]);
});
