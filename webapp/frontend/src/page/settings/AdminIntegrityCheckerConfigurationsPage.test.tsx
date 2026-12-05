import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import {
  configurationHistoryQueryKey,
  fetchConfigurationHistory,
} from '../../api/configuration-history';
import type * as IntegrityConfigurationsApi from '../../api/integrity-checker-configurations';
import {
  fetchIntegrityCheckerConfigurations,
  saveIntegrityCheckerConfiguration,
} from '../../api/integrity-checker-configurations';
import { fetchRepositories } from '../../api/repositories';
import {
  AdminIntegrityCheckerConfigurationEditPage,
  AdminIntegrityCheckerConfigurationsPage,
} from './AdminIntegrityCheckerConfigurationsPage';

let role = 'ROLE_ADMIN';
vi.mock('../../hooks/useUser', () => ({ useUser: () => ({ role }) }));
vi.mock('../../api/repositories', () => ({ fetchRepositories: vi.fn() }));
vi.mock('../../api/integrity-checker-configurations', async (importOriginal) => ({
  ...(await importOriginal<typeof IntegrityConfigurationsApi>()),
  fetchIntegrityCheckerConfigurations: vi.fn(),
  saveIntegrityCheckerConfiguration: vi.fn(),
}));
vi.mock(import('../../api/configuration-history'), async (original) => ({
  ...(await original()),
  fetchConfigurationHistory: vi.fn(),
}));

const config = {
  id: 3,
  name: 'formatjs-monorepo',
  rules: [{ assetExtension: 'json', integrityCheckerType: 'FORMATJS' }],
  repositoryIds: [7],
};
const basePath = '/settings/system/integrity-checkers';
const clients: QueryClient[] = [];

function NavigationProbe() {
  const location = useLocation();
  const navigate = useNavigate();
  return (
    <>
      <output aria-label="Current route">{location.pathname}</output>
      <button type="button" onClick={() => void navigate(-1)}>
        Browser back
      </button>
    </>
  );
}

function renderPage(path = basePath) {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  clients.push(client);
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[path]}>
        <NavigationProbe />
        <Routes>
          <Route path="/settings/system" element={<h1>System settings</h1>} />
          <Route path="/settings/system/repositories" element={<h1>Repository settings</h1>} />
          <Route
            path="/settings/system/integrity-checkers"
            element={<AdminIntegrityCheckerConfigurationsPage />}
          />
          <Route
            path={`${basePath}/new`}
            element={<AdminIntegrityCheckerConfigurationEditPage />}
          />
          <Route
            path={`${basePath}/:configurationId`}
            element={<AdminIntegrityCheckerConfigurationEditPage />}
          />
          <Route path="/settings/me" element={<h1>My settings</h1>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return client;
}
const save = () => screen.getByRole('button', { name: 'Save changes' });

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

  afterEach(() => {
    clients.splice(0).forEach((client) => client.clear());
    vi.restoreAllMocks();
  });

  it('lists configuration summaries and opens a dedicated editor', async () => {
    renderPage();
    const name = await screen.findByRole('link', { name: config.name });
    const listBreadcrumb = within(screen.getByRole('navigation', { name: 'Breadcrumb' }));
    expect(listBreadcrumb.getByRole('link', { name: 'System settings' })).toHaveAttribute(
      'href',
      '/settings/system',
    );
    expect(listBreadcrumb.getByRole('link', { name: 'Repository settings' })).toHaveAttribute(
      'href',
      '/settings/system/repositories',
    );
    expect(listBreadcrumb.getAllByRole('link')).toHaveLength(2);
    expect(listBreadcrumb.getByText('Integrity checker configurations')).toHaveAttribute(
      'aria-current',
      'page',
    );
    expect(screen.getByRole('link', { name: 'Back to repository settings' })).toHaveAttribute(
      'href',
      '/settings/system/repositories',
    );
    const row = name.closest('tr');
    expect(row).not.toBeNull();
    expect(within(row!).getByText('json')).toBeInTheDocument();
    expect(
      within(row!)
        .getAllByRole('cell')
        .map((cell) => cell.textContent),
    ).toEqual([config.name, 'json', '1', '1']);
    expect(name).toHaveAttribute('href', `${basePath}/3`);
    expect(screen.queryByRole('textbox', { name: 'Name' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Save changes' })).not.toBeInTheDocument();
    await userEvent.click(name);
    expect(await screen.findByRole('textbox', { name: 'Name' })).toHaveValue(config.name);
    expect(screen.getByLabelText('Current route')).toHaveTextContent(`${basePath}/3`);
    const editorBreadcrumb = within(screen.getByRole('navigation', { name: 'Breadcrumb' }));
    expect(editorBreadcrumb.getByText(config.name)).toHaveAttribute('aria-current', 'page');
    expect(editorBreadcrumb.getAllByRole('link').map((link) => link.textContent)).toEqual([
      'System settings',
      'Repository settings',
      'Integrity checker configurations',
    ]);
  });

  it('keeps creation available when there are no configurations', async () => {
    vi.mocked(fetchIntegrityCheckerConfigurations).mockResolvedValue({
      configurations: [],
      checkerTypes: ['FORMATJS'],
    });
    renderPage();
    await screen.findByText(/No configurations/i);
    await userEvent.click(screen.getByRole('link', { name: 'New configuration' }));
    expect(await screen.findByRole('textbox', { name: 'Name' })).toHaveValue('');
    expect(save()).toBeDisabled();
  });

  it('creates a configuration and replaces the new route with its saved editor', async () => {
    renderPage();
    await screen.findByRole('link', { name: config.name });
    await userEvent.click(screen.getByRole('link', { name: 'New configuration' }));
    expect(screen.getByLabelText('Current route')).toHaveTextContent(`${basePath}/new`);
    expect(save()).toBeDisabled();
    expect(screen.queryByRole('button', { name: 'Checker 1' })).not.toBeInTheDocument();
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
    expect(screen.getByLabelText('Current route')).toHaveTextContent(`${basePath}/4`);
    expect(screen.getByRole('heading', { name: 'python-monorepo' })).toBeInTheDocument();
    expect(save()).toBeDisabled();
    await userEvent.click(screen.getByRole('button', { name: 'Browser back' }));
    expect(await screen.findByRole('link', { name: 'python-monorepo' })).toHaveAttribute(
      'href',
      `${basePath}/4`,
    );
    expect(screen.getByLabelText('Current route').textContent).toBe(basePath);
  });

  it('opens the saved editor when returning to a creation that is still pending', async () => {
    let resolveSave!: (value: typeof config) => void;
    vi.mocked(saveIntegrityCheckerConfiguration).mockReturnValueOnce(
      new Promise((resolve) => {
        resolveSave = resolve;
      }),
    );
    renderPage();
    await screen.findByRole('link', { name: config.name });
    await userEvent.click(screen.getByRole('link', { name: 'New configuration' }));
    await userEvent.type(screen.getByRole('textbox', { name: 'Name' }), 'pending-configuration');
    await userEvent.click(save());
    await screen.findByText('Saving changes…');
    await userEvent.click(screen.getByRole('button', { name: 'Browser back' }));
    await screen.findByRole('link', { name: config.name });
    await userEvent.click(screen.getByRole('link', { name: 'New configuration' }));
    expect(await screen.findByRole('textbox', { name: 'Name' })).toHaveValue(
      'pending-configuration',
    );
    expect(save()).toBeDisabled();
    act(() => resolveSave({ id: 4, name: 'pending-configuration', rules: [], repositoryIds: [] }));
    await screen.findByText('Changes saved');
    expect(screen.getByLabelText('Current route').textContent).toBe(`${basePath}/4`);
    expect(screen.getByRole('heading', { name: 'pending-configuration' })).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveValue('pending-configuration');
    expect(save()).toBeDisabled();
    expect(saveIntegrityCheckerConfiguration).toHaveBeenCalledTimes(1);
    await userEvent.click(screen.getByRole('button', { name: 'Browser back' }));
    expect(await screen.findByRole('link', { name: 'pending-configuration' })).toHaveAttribute(
      'href',
      `${basePath}/4`,
    );
    expect(screen.getByLabelText('Current route').textContent).toBe(basePath);
  });

  it('opens a direct editor link and restores history into a draft before Save', async () => {
    vi.mocked(fetchConfigurationHistory).mockResolvedValue({
      items: [
        {
          id: 2,
          createdDate: '2025-01-01T12:00:00Z',
          before: { name: 'restored-config', rules: [] },
          after: { name: config.name, rules: config.rules },
        },
      ],
      nextBeforeId: null,
    });
    const client = renderPage(`${basePath}/3`);
    expect(await screen.findByRole('textbox', { name: 'Name' })).toHaveValue(config.name);
    expect(await screen.findByText('Example repository')).toBeInTheDocument();
    expect(
      screen.getByText(/will use the saved rules on their next integrity check/),
    ).toBeInTheDocument();
    const invalidate = vi.spyOn(client, 'invalidateQueries');
    await userEvent.click(screen.getByRole('button', { name: 'View history' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Restore previous values' }));
    expect(screen.getByRole('table', { name: 'Restore preview' })).toHaveTextContent(
      'restored-config',
    );
    await userEvent.click(screen.getByRole('button', { name: 'Use these values' }));
    expect(fetchConfigurationHistory).toHaveBeenCalledWith(
      { integrityConfigurationId: 3 },
      undefined,
    );
    expect(screen.getByText(/runs zero checks/)).toBeInTheDocument();
    expect(saveIntegrityCheckerConfiguration).not.toHaveBeenCalled();
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveValue('restored-config');
    await userEvent.click(save());
    await screen.findByText('Changes saved');
    expect(saveIntegrityCheckerConfiguration).toHaveBeenCalledWith(
      { id: 3, name: 'restored-config', rules: [] },
      expect.anything(),
    );
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['repository-integrity-checkers'] });
    expect(invalidate).toHaveBeenCalledWith({
      queryKey: configurationHistoryQueryKey({ integrityConfigurationId: 3 }),
    });
  });

  it('explains which name or checker rule needs attention before saving', async () => {
    const user = userEvent.setup();
    renderPage(`${basePath}/3`);
    const name = await screen.findByRole('textbox', { name: 'Name' });
    const footer = within(screen.getByLabelText('Settings actions'));
    await user.clear(name);
    await user.type(name, '   ');
    expect(save()).toBeDisabled();
    expect(footer.getByText('Enter a configuration name.')).toBeVisible();
    await user.clear(name);
    await user.type(name, 'Updated checks');
    await user.click(screen.getByRole('button', { name: 'Add rule' }));
    await user.click(screen.getByRole('button', { name: 'Add rule' }));
    expect(save()).toBeDisabled();
    expect(footer.getByText('Choose a checker for rule 2 or remove that rule.')).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Checker 2' }));
    await user.click(screen.getByRole('button', { name: 'PYTHON_FPRINT' }));
    expect(footer.getByText('Choose a checker for rule 3 or remove that rule.')).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Remove rule 3' }));
    expect(save()).toBeEnabled();
    expect(footer.queryByText(/Choose a checker/)).not.toBeInTheDocument();
  });

  it('keeps edits on save failure and discards back to the saved values', async () => {
    vi.mocked(saveIntegrityCheckerConfiguration).mockRejectedValueOnce(
      new Error('Duplicate configuration name'),
    );
    renderPage(`${basePath}/3`);
    await screen.findByRole('textbox', { name: 'Name' });
    await userEvent.clear(screen.getByRole('textbox', { name: 'Name' }));
    await userEvent.type(screen.getByRole('textbox', { name: 'Name' }), 'existing-name');
    await userEvent.click(save());
    expect(await screen.findByRole('alert')).toHaveTextContent('Duplicate configuration name');
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveValue('existing-name');
    await userEvent.click(screen.getByRole('button', { name: 'Discard changes' }));
    expect(screen.getByRole('textbox', { name: 'Name' })).toHaveValue('formatjs-monorepo');
    expect(save()).toBeDisabled();
  });

  it('keeps the editor open while a save is pending', async () => {
    let resolveSave!: (value: typeof config) => void;
    vi.mocked(saveIntegrityCheckerConfiguration).mockReturnValueOnce(
      new Promise((resolve) => {
        resolveSave = resolve;
      }),
    );
    const confirm = vi.spyOn(window, 'confirm');
    renderPage(`${basePath}/3`);
    await userEvent.type(await screen.findByRole('textbox', { name: 'Name' }), '-edited');
    await userEvent.click(save());
    await screen.findByText('Saving changes…');
    expect(save()).toBeDisabled();
    await userEvent.click(screen.getByRole('link', { name: 'Back to configurations' }));
    expect(screen.getByLabelText('Current route').textContent).toBe(`${basePath}/3`);
    expect(confirm).not.toHaveBeenCalled();
    act(() => resolveSave({ ...config, name: `${config.name}-edited` }));
    await screen.findByText('Changes saved');
    expect(save()).toBeDisabled();
  });

  it('can remove the last rule without losing the configuration', async () => {
    renderPage(`${basePath}/3`);
    await userEvent.click(await screen.findByRole('button', { name: 'Remove rule 1' }));
    expect(screen.queryByRole('button', { name: 'Checker 1' })).not.toBeInTheDocument();
    await userEvent.click(save());
    await screen.findByText('Changes saved');
    expect(saveIntegrityCheckerConfiguration).toHaveBeenCalledWith(
      { id: 3, name: config.name, rules: [] },
      expect.anything(),
    );
  });

  it.each([
    ['System settings', '/settings/system'],
    ['Repository settings', '/settings/system/repositories'],
    ['Integrity checker configurations', basePath],
    ['Back to configurations', basePath],
  ])('asks before discarding a draft through the %s link', async (name, path) => {
    const confirm = vi
      .spyOn(window, 'confirm')
      .mockReturnValueOnce(false)
      .mockReturnValueOnce(true);
    const user = userEvent.setup();
    renderPage(`${basePath}/3`);
    const input = await screen.findByRole('textbox', { name: 'Name' });
    await user.type(input, '-edited');
    const link = screen.getByRole('link', { name });
    expect(link).toHaveAttribute('href', path);
    await user.click(link);
    expect(input).toHaveValue(`${config.name}-edited`);
    expect(screen.getByLabelText('Current route').textContent).toBe(`${basePath}/3`);
    await user.click(link);
    expect(screen.getByLabelText('Current route').textContent).toBe(path);
    expect(confirm).toHaveBeenCalledTimes(2);
    await user.click(screen.getByRole('button', { name: 'Browser back' }));
    expect(await screen.findByRole('textbox', { name: 'Name' })).toHaveValue(config.name);
    expect(saveIntegrityCheckerConfiguration).not.toHaveBeenCalled();
  });

  it('warns before unloading an unsaved draft and clears the warning after discarding', async () => {
    renderPage(`${basePath}/3`);
    await userEvent.type(await screen.findByRole('textbox', { name: 'Name' }), '-edited');
    const dirtyUnload = new Event('beforeunload', { cancelable: true });
    fireEvent(window, dirtyUnload);
    expect(dirtyUnload.defaultPrevented).toBe(true);
    await userEvent.click(screen.getByRole('button', { name: 'Discard changes' }));
    const cleanUnload = new Event('beforeunload', { cancelable: true });
    fireEvent(window, cleanUnload);
    expect(cleanUnload.defaultPrevented).toBe(false);
  });

  it('retains a draft and unload protection across browser Back navigation', async () => {
    renderPage();
    await userEvent.click(await screen.findByRole('link', { name: config.name }));
    await userEvent.type(await screen.findByRole('textbox', { name: 'Name' }), '-edited');
    await userEvent.click(screen.getByRole('button', { name: 'Browser back' }));
    await screen.findByRole('link', { name: config.name });
    const retainedUnload = new Event('beforeunload', { cancelable: true });
    fireEvent(window, retainedUnload);
    expect(retainedUnload.defaultPrevented).toBe(true);
    await userEvent.click(screen.getByRole('link', { name: config.name }));
    expect(await screen.findByRole('textbox', { name: 'Name' })).toHaveValue(
      'formatjs-monorepo-edited',
    );
    expect(save()).toBeEnabled();
    await userEvent.click(screen.getByRole('button', { name: 'Discard changes' }));
    const discardedUnload = new Event('beforeunload', { cancelable: true });
    fireEvent(window, discardedUnload);
    expect(discardedUnload.defaultPrevented).toBe(false);
  });

  it.each(['unknown', '999'])(
    'does not allow editing a missing configuration at %s',
    async (id) => {
      renderPage(`${basePath}/${id}`);
      expect(await screen.findByRole('alert')).toHaveTextContent('Configuration not found');
      expect(screen.queryByRole('textbox', { name: 'Name' })).not.toBeInTheDocument();
      expect(screen.queryByRole('button', { name: 'Save changes' })).not.toBeInTheDocument();
      expect(saveIntegrityCheckerConfiguration).not.toHaveBeenCalled();
    },
  );

  it('retries a failed configuration load', async () => {
    vi.mocked(fetchIntegrityCheckerConfigurations).mockRejectedValueOnce(new Error('Unavailable'));
    renderPage();
    expect(await screen.findByRole('alert')).toHaveTextContent('Unavailable');
    await userEvent.click(screen.getByRole('button', { name: 'Retry configurations' }));
    expect(await screen.findByRole('link', { name: config.name })).toHaveAttribute(
      'href',
      `${basePath}/3`,
    );
  });

  it('keeps an editor load failure separate from a missing configuration', async () => {
    vi.mocked(fetchIntegrityCheckerConfigurations).mockRejectedValueOnce(new Error('Unavailable'));
    renderPage(`${basePath}/3`);
    expect(await screen.findByRole('alert')).toHaveTextContent('Unavailable');
    expect(screen.queryByText(/Configuration not found/)).not.toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: 'Name' })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Retry configurations' }));
    expect(await screen.findByRole('textbox', { name: 'Name' })).toHaveValue(config.name);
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

  it.each([`${basePath}/new`, `${basePath}/3`])(
    'denies non-admin access to editor route %s without fetching data',
    (path) => {
      role = 'ROLE_TRANSLATOR';
      renderPage(path);
      expect(screen.getByRole('heading', { name: 'My settings' })).toBeInTheDocument();
      expect(fetchIntegrityCheckerConfigurations).not.toHaveBeenCalled();
    },
  );
});
