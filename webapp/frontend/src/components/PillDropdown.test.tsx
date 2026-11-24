import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';

import { PillDropdown } from './PillDropdown';

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

it('opens above a low trigger and caps tall menus to the space available', () => {
  vi.stubGlobal('innerHeight', 700);
  vi.spyOn(HTMLElement.prototype, 'scrollHeight', 'get').mockReturnValue(300);
  render(
    <PillDropdown
      value="a"
      options={[
        { value: 'a', label: 'First' },
        { value: 'b', label: 'Second' },
      ]}
      onChange={vi.fn()}
    />,
  );
  const trigger = screen.getByRole('button', { name: 'First' });
  const bounds = vi.spyOn(trigger, 'getBoundingClientRect');
  bounds.mockReturnValue(new DOMRect(30, 600, 100, 32));
  fireEvent.click(trigger);
  const menu = screen.getByRole('menu');
  expect(menu).toHaveStyle({ top: '292px' });

  vi.stubGlobal('innerHeight', 400);
  bounds.mockReturnValue(new DOMRect(30, 250, 100, 32));
  fireEvent.resize(window);
  expect(menu).toHaveStyle({ top: '16px', maxHeight: '226px' });
});
