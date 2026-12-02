import { fireEvent, render, screen, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import { LocaleMultiSelect } from './LocaleMultiSelect';

describe('LocaleMultiSelect', () => {
  it('selects Source from the preset strip, closes it, and allows returning to a locale', () => {
    const onSelectSource = vi.fn();
    const onChange = vi.fn();
    const props = {
      options: [
        { tag: 'fr', label: 'French' },
        { tag: 'de', label: 'German' },
      ],
      selectedTags: ['fr'],
      onChange,
      onSelectSource,
      showSelectionPresets: true,
    };
    const view = render(<LocaleMultiSelect {...props} />);
    const trigger = screen.getByRole('button', { name: 'Locales' });
    fireEvent.click(trigger);
    fireEvent.click(screen.getByRole('button', { name: 'Show sources only' }));
    expect(onSelectSource).toHaveBeenCalledOnce();
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    expect(trigger).toHaveFocus();
    view.rerender(<LocaleMultiSelect {...props} sourceOnly />);
    expect(trigger).toHaveTextContent('Source');
    fireEvent.click(trigger);
    expect(screen.getByRole('button', { name: 'Show sources only' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
    expect(screen.getByRole('button', { name: 'Clear locale selection' })).toHaveAttribute(
      'aria-pressed',
      'false',
    );
    expect(screen.getByRole('checkbox', { name: /French/ })).not.toBeChecked();
    fireEvent.click(screen.getByRole('checkbox', { name: /German/ }));
    expect(onChange).toHaveBeenCalledWith(['de']);
  });

  it('uses the locale name and code for a single selection without locale presets', () => {
    render(
      <LocaleMultiSelect
        options={[{ tag: 'fr', label: 'French' }]}
        selectedTags={['fr']}
        onChange={vi.fn()}
        selectionMode="single"
        myLocaleTags={['fr']}
        showSelectionPresets
      />,
    );

    const trigger = screen.getByRole('button', { name: 'Locales' });
    expect(trigger).toHaveTextContent('French');
    fireEvent.click(trigger);
    const menu = screen.getByRole('menu');
    expect(within(menu).getByRole('radio', { name: 'French fr' })).toBeChecked();
    expect(within(menu).queryByRole('button')).not.toBeInTheDocument();
  });

  it('shows locale presets instead of legacy bulk action links', () => {
    const handleChange = vi.fn();

    render(
      <LocaleMultiSelect
        options={[
          { tag: 'sq', label: 'Albanian' },
          { tag: 'sq-AL', label: 'Albanian (Albania)' },
          { tag: 'am', label: 'Amharic' },
        ]}
        selectedTags={[]}
        onChange={handleChange}
        myLocaleTags={['sq', 'am']}
        showSelectionPresets
      />,
    );

    fireEvent.click(screen.getByRole('button', { name: 'Locales' }));

    const menu = screen.getByRole('menu');
    expect(within(menu).getByRole('button', { name: 'Select all locales' })).toHaveTextContent(
      'All',
    );
    expect(within(menu).getByRole('button', { name: 'Select your locales' })).toHaveTextContent(
      'My locales',
    );
    expect(within(menu).getByRole('button', { name: 'Clear locale selection' })).toHaveTextContent(
      'None',
    );
    expect(within(menu).queryByRole('button', { name: 'Select all' })).not.toBeInTheDocument();
    expect(within(menu).queryByRole('button', { name: 'Clear' })).not.toBeInTheDocument();

    fireEvent.click(within(menu).getByRole('button', { name: 'Select your locales' }));

    expect(handleChange).toHaveBeenCalledWith(['sq', 'am']);
  });
});
