import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { TextTranslationPage } from './TextTranslationPage';

const mocks = vi.hoisted(() => ({
  translateText: vi.fn(),
}));

vi.mock('../../api/text-translation', () => ({
  translateText: mocks.translateText,
}));

describe('TextTranslationPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('submits the source text and target locale, then displays the result', async () => {
    const user = userEvent.setup();
    mocks.translateText.mockResolvedValue({ translation: '[fr] Hello world' });

    render(<TextTranslationPage />);

    expect(screen.getByRole('button', { name: 'Translate' })).toBeDisabled();
    await user.type(screen.getByLabelText('Source text'), 'Hello world');
    await user.click(screen.getByRole('button', { name: 'Translate' }));

    expect(mocks.translateText).toHaveBeenCalledWith({
      source: 'Hello world',
      targetLocale: 'fr',
    });
    expect(await screen.findByText('[fr] Hello world')).toBeInTheDocument();
  });

  it('disables the form while a translation is running', async () => {
    const user = userEvent.setup();
    let finishTranslation: ((result: { translation: string }) => void) | undefined;
    mocks.translateText.mockReturnValue(
      new Promise<{ translation: string }>((resolve) => {
        finishTranslation = resolve;
      }),
    );

    render(<TextTranslationPage />);
    await user.type(screen.getByLabelText('Source text'), 'Hello world');
    await user.click(screen.getByRole('button', { name: 'Translate' }));

    expect(screen.getByRole('button', { name: 'Translating…' })).toBeDisabled();
    finishTranslation?.({ translation: '[fr] Hello world' });

    await waitFor(() => expect(screen.getByRole('button', { name: 'Translate' })).toBeEnabled());
  });

  it('displays translation errors', async () => {
    const user = userEvent.setup();
    mocks.translateText.mockRejectedValue(new Error('Translation is unavailable'));

    render(<TextTranslationPage />);
    await user.type(screen.getByLabelText('Source text'), 'Hello world');
    await user.click(screen.getByRole('button', { name: 'Translate' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Translation is unavailable');
  });
});
