import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import type * as IntegrityConfigurationsApi from '../../api/integrity-checker-configurations';
import {
  fetchIntegrityCheckerConfigurations,
  saveIntegrityCheckerConfiguration,
} from '../../api/integrity-checker-configurations';
import { fetchRepositories } from '../../api/repositories';
import { AdminIntegrityCheckerConfigurationsPage } from './AdminIntegrityCheckerConfigurationsPage';

let role = 'ROLE_ADMIN';
vi.mock('../../hooks/useUser', () => ({ useUser: () => ({ role }) }));
vi.mock('../../api/repositories', () => ({ fetchRepositories: vi.fn() }));
vi.mock('../../api/integrity-checker-configurations', async (importOriginal) => ({
  ...(await importOriginal<typeof IntegrityConfigurationsApi>()),
  fetchIntegrityCheckerConfigurations: vi.fn(),
  saveIntegrityCheckerConfiguration: vi.fn(),
}));
vi.mock('./ConfigurationHistory', () => ({
  IntegrityConfigurationHistory: ({
    onRestore,
  }: {
    onRestore: (values: { name: string }) => void;
  }) => (
    <button onClick={() => onRestore({ name: 'restored-config' })}>Restore profile draft</button>
  ),
}));

const config = {
  id: 3,
  name: 'formatjs-monorepo',
  rules: [{ assetExtension: 'json', integrityCheckerType: 'FORMATJS' }],
  repositoryIds: [7],
};
function renderPage() {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={['/settings/system/integrity-checkers']}>
        <Routes>
          <Route
            path="/settings/system/integrity-checkers"
            element={<AdminIntegrityCheckerConfigurationsPage />}
          />
          <Route path="/settings/me" element={<h1>My settings</h1>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return client;
}
const save = () => screen.getByRole('button', { name: 'Save changes' });
async function selectExisting() {
  await waitFor(() =>
    expect(screen.getByRole('button', { name: 'Integrity checker configuration' })).toBeEnabled(),
  );
  await userEvent.click(screen.getByRole('button', { name: 'Integrity checker configuration' }));
  await userEvent.click(screen.getByRole('button', { name: 'formatjs-monorepo' }));
}
describe('AdminIntegrityCheckerConfigurationsPage', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    role = 'ROLE_ADMIN';
    vi.mocked(fetchIntegrityCheckerConfigurations).mockResolvedValue({
      configurations: [config],
      checkerTypes: ['FORMATJS', 'PYTHON_FPRINT'],
    });
    vi.mocked(fetchRepositories).mockResolvedValue([{ id: 7, name: 'Example repository' }]);
    vi.mocked(saveIntegrityCheckerConfiguration).mockImplementation(({ id, ...values }) =>
      Promise.resolve({
        id: id ?? 4,
        ...values,
        repositoryIds: id ? [7] : [],
      }),
    );
  });
  it('creates a named configuration without selecting or seeding checker rules', async () => {
    renderPage();
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'New configuration' })).toBeEnabled(),
    );
    await userEvent.click(screen.getByRole('button', { name: 'New configuration' }));
    expect(save()).toBeDisabled();
    await userEvent.type(screen.getByRole('textbox', { name: 'Name' }), 'python-monorepo');
    await userEvent.click(screen.getByRole('button', { name: 'Add rule' }));
    expect(save()).toBeDisabled();
    await userEvent.type(screen.getByRole('textbox', { name: 'Asset extension 1' }), 'json');
    await userEvent.click(screen.getByRole('button', { name: 'Checker 1' }));
    await userEvent.click(screen.getByRole('button', { name: 'PYTHON_FPRINT' }));
    await userEvent.click(save());
    await screen.findByText('Changes saved');
    expect(saveIntegrityCheckerConfiguration).toHaveBeenCalledWith(
      {
        name: 'python-monorepo',
        rules: [{ assetExtension: 'json', integrityCheckerType: 'PYTHON_FPRINT' }],
      },
      expect.anything(),
    );
    expect(
      screen.getByRole('button', { name: 'Integrity checker configuration' }),
    ).toHaveTextContent('python-monorepo');
    expect(save()).toBeDisabled();
  });
  it('shows affected repositories and restores an editable draft before Save', async () => {
    const client = renderPage();
    await selectExisting();
    expect(screen.getByText('Example repository')).toBeInTheDocument();
    expect(
      screen.getByText(/Existing translations are not rechecked automatically/),
    ).toBeInTheDocument();
    const invalidate = vi.spyOn(client, 'invalidateQueries');
    await userEvent.click(screen.getByRole('button', { name: 'Restore profile draft' }));
    expect(saveIntegrityCheckerConfiguration).not.toHaveBeenCalled();
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveValue('restored-config');
    await userEvent.click(save());
    await screen.findByText('Changes saved');
    expect(saveIntegrityCheckerConfiguration).toHaveBeenCalledWith(
      { id: 3, name: 'restored-config', rules: config.rules },
      expect.anything(),
    );
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['repository-integrity-checkers'] });
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['configuration-history'] });
  });
  it('keeps edits on save failure and discards back to the saved values', async () => {
    vi.mocked(saveIntegrityCheckerConfiguration).mockRejectedValueOnce(
      new Error('Duplicate configuration name'),
    );
    renderPage();
    await selectExisting();
    await userEvent.clear(screen.getByRole('textbox', { name: 'Name' }));
    await userEvent.type(screen.getByRole('textbox', { name: 'Name' }), 'existing-name');
    await userEvent.click(save());
    expect(await screen.findByRole('alert')).toHaveTextContent('Duplicate configuration name');
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveValue('existing-name');
    await userEvent.click(screen.getByRole('button', { name: 'Discard changes' }));
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveValue('formatjs-monorepo');
    expect(save()).toBeDisabled();
  });
  it('retains unsaved edits when switching configurations is cancelled', async () => {
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
    renderPage();
    await selectExisting();
    await userEvent.type(screen.getByRole('textbox', { name: 'Name' }), '-edited');
    await userEvent.click(screen.getByRole('button', { name: 'New configuration' }));
    expect(confirm).toHaveBeenCalled();
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveValue('formatjs-monorepo-edited');
    confirm.mockRestore();
  });
  it('retries a failed configuration load', async () => {
    vi.mocked(fetchIntegrityCheckerConfigurations).mockRejectedValueOnce(new Error('Unavailable'));
    renderPage();
    expect(await screen.findByRole('alert')).toHaveTextContent('Unavailable');
    await userEvent.click(screen.getByRole('button', { name: 'Retry configurations' }));
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'New configuration' })).toBeEnabled(),
    );
  });
  it.each(['ROLE_PM', 'ROLE_TRANSLATOR', 'ROLE_USER'])(
    'denies %s without fetching configuration data',
    (value) => {
      role = value;
      renderPage();
      expect(screen.getByRole('heading', { name: 'My settings' })).toBeInTheDocument();
      expect(fetchIntegrityCheckerConfigurations).not.toHaveBeenCalled();
    },
  );
});
