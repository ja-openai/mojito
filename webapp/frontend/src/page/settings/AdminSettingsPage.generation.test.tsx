import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { AdminSettingsPage } from './AdminSettingsPage';

let currentRole = 'ROLE_ADMIN';
vi.mock('../../hooks/useUser', () => ({ useUser: () => ({ role: currentRole }) }));

function renderDirectory() {
  render(
    <MemoryRouter initialEntries={['/settings/system']}>
      <Routes>
        <Route path="/settings/system" element={<AdminSettingsPage />} />
        <Route
          path="/settings/system/repositories"
          element={<h1>Repository settings destination</h1>}
        />
        <Route path="/settings/me" element={<h1>My settings destination</h1>} />
      </Routes>
    </MemoryRouter>,
  );
}

describe('repository settings directory entry', () => {
  beforeEach(() => {
    currentRole = 'ROLE_ADMIN';
  });

  it('groups the shared locale and checker settings under Repository settings', async () => {
    renderDirectory();
    expect(
      screen.queryByRole('button', {
        name: /^(Global translation locales|Localized file generation|Integrity checker configurations)/,
      }),
    ).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: /Repository settings/ }));
    expect(
      await screen.findByRole('heading', { name: 'Repository settings destination' }),
    ).toBeInTheDocument();
  });

  it.each(['ROLE_PM', 'ROLE_TRANSLATOR', 'ROLE_USER'])('hides the entry from %s', (role) => {
    currentRole = role;
    renderDirectory();

    expect(screen.queryByRole('button', { name: /Repository settings/ })).not.toBeInTheDocument();
  });
});
