import { screen, waitFor } from '@testing-library/react';
import { expect } from 'vitest';

export function findEnabledManualReviewButton() {
  return waitFor(() => {
    const button = screen.getByText('Review', { selector: 'button' });
    expect(button).toBeEnabled();
    expect(button).toHaveAccessibleName('Review');
    return button;
  });
}
