import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';

import { SingleSelectDropdown } from './SingleSelectDropdown';

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

it('opens above a low button so the last option remains reachable', async () => {
  vi.stubGlobal('innerHeight', 700);
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockImplementation(function (
    this: HTMLElement,
  ) {
    return this.getAttribute('role') === 'menu'
      ? new DOMRect(16, 0, 343, 260)
      : new DOMRect(16, 590, 343, 40);
  });
  const select = vi.fn();
  render(
    <SingleSelectDropdown
      label="Choose a value"
      options={[
        { value: 'first', label: 'First' },
        { value: 'last', label: 'Last' },
      ]}
      value="first"
      onChange={select}
      searchable={false}
    />,
  );
  await userEvent.click(screen.getByRole('button', { name: 'Choose a value' }));
  const menu = screen.getByRole('menu');
  await waitFor(() => expect(menu).toHaveStyle({ position: 'fixed', top: '322px' }));
  await userEvent.click(screen.getByRole('button', { name: 'Last' }));
  expect(select).toHaveBeenCalledWith('last');
});
