import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { fetchRepositories } from '../../api/repositories';
import {
  saveSourceChangeBundle,
  type SourceChangeBundle,
  type SourceChangeSaveResult,
} from '../../api/source-change-bundles';
import { loadSourceChangeItem } from './source-change-search';
import { SourceChangeBundleDialog } from './SourceChangeBundleDialog';

vi.mock('./source-change-search', () => ({ loadSourceChangeItem: vi.fn() }));
vi.mock('../../api/source-change-bundles', () => ({
  saveSourceChangeBundle: vi.fn(),
}));
vi.mock('../../api/repositories', () => ({ fetchRepositories: vi.fn() }));
vi.mock('../../components/TranslationTextEditor', () => ({
  TranslationTextEditor: ({
    value,
    ariaLabel,
    onChange,
    readOnly,
  }: {
    value: string;
    ariaLabel: string;
    onChange: (value: string) => void;
    readOnly: boolean;
  }) => (
    <textarea
      aria-label={ariaLabel}
      value={value}
      disabled={readOnly}
      onChange={(event) => onChange(event.target.value)}
    />
  ),
}));

const bundle: SourceChangeBundle = {
  importId: 'f77006d9-7ea8-40bf-aa07-87c1ed580380',
  dryRun: true,
  strings: [
    {
      itemId: 'source-41',
      tmTextUnitId: 41,
      assetId: 3,
      assetPath: 'messages.json',
      repositoryName: 'sample-app',
      name: 'save_changes',
      source: "Can't save changes",
      newSource: "Can't save changes",
      comment: 'Shown when saving fails',
      pluralForm: null,
      pluralFormOther: null,
      translations: [
        {
          localeId: 2,
          locale: 'fr',
          tmTextUnitCurrentVariantId: 71,
          tmTextUnitVariantId: 81,
          target: 'Impossible de sauvegarder',
          targetComment: 'Existing note',
          newTarget: 'Impossible de sauvegarder',
          status: 'APPROVED',
          includedInLocalizedFile: true,
          decision: 'REUSE',
        },
        {
          localeId: 3,
          locale: 'ja',
          tmTextUnitCurrentVariantId: 72,
          tmTextUnitVariantId: 82,
          target: '保存できません',
          targetComment: null,
          newTarget: '保存できません',
          status: 'APPROVED',
          includedInLocalizedFile: true,
          decision: 'REUSE',
        },
        {
          localeId: 4,
          locale: 'de',
          tmTextUnitCurrentVariantId: null,
          tmTextUnitVariantId: null,
          target: null,
          targetComment: null,
          newTarget: null,
          status: null,
          includedInLocalizedFile: false,
          decision: 'SKIP',
        },
      ],
    },
  ],
};
const preview: SourceChangeSaveResult = {
  importId: bundle.importId,
  dryRun: true,
  strings: [
    {
      itemId: 'source-41',
      tmTextUnitId: 41,
      newTmTextUnitId: null,
      status: 'PREVIEWED',
      error: null,
      translations: [
        {
          localeId: 2,
          locale: 'fr',
          tmTextUnitId: 41,
          tmTextUnitVariantId: 81,
          action: 'REUSE',
          target: 'Impossible de sauvegarder',
          status: 'APPROVED',
          includedInLocalizedFile: true,
        },
      ],
    },
  ],
};
const applied: SourceChangeSaveResult = {
  ...preview,
  dryRun: false,
  strings: [{ ...preview.strings[0], status: 'APPLIED', newTmTextUnitId: 42 }],
};

async function open() {
  const onClose = vi.fn();
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <SourceChangeBundleDialog tmTextUnitId={41} onClose={onClose} />
      </MemoryRouter>
    </QueryClientProvider>,
  );
  await screen.findByLabelText('Replacement source');
  return { user: userEvent.setup(), onClose };
}
function changeSource(value = 'Can’t save changes') {
  fireEvent.change(screen.getByLabelText('Replacement source'), { target: { value } });
}

beforeEach(() => {
  vi.clearAllMocks();
  vi.spyOn(crypto, 'randomUUID').mockReturnValue('f77006d9-7ea8-40bf-aa07-87c1ed580380');
  vi.mocked(loadSourceChangeItem).mockResolvedValue(structuredClone(bundle.strings[0]));
  vi.mocked(saveSourceChangeBundle).mockResolvedValue(structuredClone(preview));
  vi.mocked(fetchRepositories).mockResolvedValue([]);
});

describe('SourceChangeBundleDialog', () => {
  it('loads all configured locales, previews immutable baselines, then explicitly applies', async () => {
    const { user, onClose } = await open();
    expect(loadSourceChangeItem).toHaveBeenCalledWith(41);
    expect(screen.getByRole('button', { name: 'Apply source change' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Preview changes' })).toBeDisabled();
    expect(screen.getByLabelText('ja action')).toBeEnabled();
    expect(screen.getByLabelText('ja action')).toHaveValue('REUSE');
    expect(screen.getByText('Missing translation')).toBeInTheDocument();
    expect(
      within(screen.getByLabelText('de action')).getByRole('option', { name: 'Keep translation' }),
    ).toBeDisabled();
    changeSource();
    await user.click(screen.getByRole('button', { name: 'Preview changes' }));
    await screen.findByText('Ready to apply');
    const expected = {
      ...bundle,
      strings: [{ ...bundle.strings[0], newSource: 'Can’t save changes' }],
    };
    expect(saveSourceChangeBundle).toHaveBeenLastCalledWith(expected);
    expect(screen.getByRole('button', { name: 'Apply source change' })).toBeEnabled();
    vi.mocked(saveSourceChangeBundle).mockResolvedValueOnce(applied);
    await user.click(screen.getByRole('button', { name: 'Apply source change' }));
    await screen.findByText('Source change prepared');
    expect(saveSourceChangeBundle).toHaveBeenLastCalledWith({
      ...expected,
      dryRun: false,
    });
    expect(screen.getByRole('link', { name: 'Open prepared source #42' })).toHaveAttribute(
      'href',
      '/text-units/42',
    );
    expect(
      screen.getByText(
        'Your normal source push is still required to activate the prepared source.',
      ),
    ).toBeInTheDocument();
    expect(screen.getByLabelText('Replacement source')).toBeDisabled();
    await user.click(screen.getByRole('link', { name: 'Open prepared source #42' }));
    expect(onClose).toHaveBeenCalledOnce();
  });

  it('invalidates preview after source or review edits and preserves donor status on target overrides', async () => {
    const { user } = await open();
    changeSource();
    await user.click(screen.getByRole('button', { name: 'Preview changes' }));
    await screen.findByText('Ready to apply');
    changeSource('Cannot save changes');
    expect(screen.queryByText('Ready to apply')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Apply source change' })).toBeDisabled();
    await user.selectOptions(screen.getByLabelText('fr action'), 'REPLACE');
    fireEvent.change(screen.getByLabelText('fr proposed translation'), {
      target: { value: 'Enregistrement impossible' },
    });
    await user.click(screen.getByRole('button', { name: 'Preview changes' }));
    await screen.findByText('Ready to apply');
    expect(vi.mocked(saveSourceChangeBundle).mock.lastCall?.[0].strings[0].translations[0]).toEqual(
      {
        ...bundle.strings[0].translations[0],
        decision: 'REPLACE',
        newTarget: 'Enregistrement impossible',
      },
    );
  });

  it('exports empty overrides for missing translations', async () => {
    const { user } = await open();
    changeSource();
    await user.selectOptions(screen.getByLabelText('de action'), 'REPLACE');
    expect(screen.getByLabelText('de proposed translation')).toHaveValue('');
    await user.click(screen.getByRole('button', { name: 'Preview changes' }));
    await screen.findByText('Ready to apply');
    const request = vi.mocked(saveSourceChangeBundle).mock.lastCall?.[0];
    expect(request?.strings[0].translations[2]).toEqual({
      ...bundle.strings[0].translations[2],
      decision: 'REPLACE',
      newTarget: '',
    });
    await user.selectOptions(screen.getByLabelText('de action'), 'SKIP');
    expect(screen.getByRole('button', { name: 'Preview changes' })).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Apply source change' })).toBeDisabled();
  });

  it('discards a target override when changing a locale to skip', async () => {
    const { user } = await open();
    changeSource();
    await user.selectOptions(screen.getByLabelText('fr action'), 'REPLACE');
    fireEvent.change(screen.getByLabelText('fr proposed translation'), {
      target: { value: 'Nouvelle version' },
    });
    await user.selectOptions(screen.getByLabelText('fr action'), 'SKIP');
    await user.click(screen.getByRole('button', { name: 'Preview changes' }));
    await screen.findByText('Ready to apply');
    expect(vi.mocked(saveSourceChangeBundle).mock.lastCall?.[0].strings[0].translations[0]).toEqual(
      {
        ...bundle.strings[0].translations[0],
        decision: 'SKIP',
      },
    );
  });

  it.each([
    'fr translation changed since export',
    'Destination translation differs from the proposed target: fr',
  ])('blocks apply when the preview reports %s', async (error) => {
    vi.mocked(saveSourceChangeBundle).mockResolvedValue({
      ...preview,
      strings: [{ ...preview.strings[0], status: 'CONFLICT', translations: [], error }],
    });
    const { user } = await open();
    changeSource();
    await user.click(screen.getByRole('button', { name: 'Preview changes' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(error);
    expect(screen.getByRole('button', { name: 'Apply source change' })).toBeDisabled();
  });

  it('shows rejected translation integrity results and still applies the source change', async () => {
    const rejected = structuredClone(preview);
    rejected.strings[0].translations[0] = {
      ...rejected.strings[0].translations[0],
      status: 'TRANSLATION_NEEDED',
      includedInLocalizedFile: false,
      integrityError: 'Missing required placeholder: {count}',
    };
    vi.mocked(saveSourceChangeBundle)
      .mockResolvedValueOnce(rejected)
      .mockResolvedValueOnce({
        ...rejected,
        dryRun: false,
        strings: [{ ...rejected.strings[0], status: 'APPLIED', newTmTextUnitId: 42 }],
      });
    const { user } = await open();
    changeSource('Can’t save {count} changes');
    await user.click(screen.getByRole('button', { name: 'Preview changes' }));
    const summary = await screen.findByRole('region', { name: 'Source change preview' });
    expect(summary).toHaveTextContent('Ready to apply');
    expect(summary).toHaveTextContent('Status: Accepted → Rejected');
    expect(summary).toHaveTextContent('Excluded from output');
    expect(within(summary).getByRole('alert')).toHaveTextContent(
      'Integrity check failed: Missing required placeholder: {count}',
    );
    expect(screen.getByRole('button', { name: 'Apply source change' })).toBeEnabled();
    await user.click(screen.getByRole('button', { name: 'Apply source change' }));
    const saved = await screen.findByRole('region', { name: 'Source change result' });
    expect(saved).toHaveTextContent('Source change prepared');
    expect(saved).toHaveTextContent('Rejected');
    expect(saved).toHaveTextContent('Excluded from output');
    expect(within(saved).getByRole('alert')).toHaveTextContent('Missing required placeholder');
    expect(vi.mocked(saveSourceChangeBundle).mock.lastCall?.[0].dryRun).toBe(false);
  });

  it('locks an uncertain submission and retries the exact same payload and import ID', async () => {
    const { user } = await open();
    changeSource();
    await user.click(screen.getByRole('button', { name: 'Preview changes' }));
    await screen.findByText('Ready to apply');
    vi.mocked(saveSourceChangeBundle).mockRejectedValueOnce(new Error('Connection lost'));
    await user.click(screen.getByRole('button', { name: 'Apply source change' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Connection lost');
    const initialApply = vi.mocked(saveSourceChangeBundle).mock.lastCall?.[0];
    expect(screen.getByLabelText('Replacement source')).toBeDisabled();
    vi.mocked(saveSourceChangeBundle).mockResolvedValueOnce({
      ...applied,
      strings: [{ ...applied.strings[0], status: 'REPLAYED' }],
    });
    await user.click(screen.getByRole('button', { name: 'Retry same import' }));
    await screen.findByText('Already applied — original result returned');
    expect(saveSourceChangeBundle).toHaveBeenLastCalledWith(initialApply);
  });

  it('keeps applied sources available when opening review setup fails, without resubmitting', async () => {
    const { user, onClose } = await open();
    changeSource();
    await user.click(screen.getByRole('button', { name: 'Preview changes' }));
    await screen.findByText('Ready to apply');
    vi.mocked(saveSourceChangeBundle).mockResolvedValueOnce(applied);
    await user.click(screen.getByRole('button', { name: 'Apply source change' }));
    await user.click(await screen.findByRole('button', { name: 'Open review setup' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('prepared source repository');
    // An unrecognized repository leaves the applied receipt visible for later handoff.
    expect(screen.getByRole('link', { name: 'Open prepared source #42' })).toBeInTheDocument();
    expect(saveSourceChangeBundle).toHaveBeenCalledTimes(2);
    expect(onClose).not.toHaveBeenCalled();
  });

  it('confirms discarding an unapplied draft', async () => {
    const { user, onClose } = await open();
    changeSource();
    await user.click(screen.getByRole('button', { name: /^Close$/ }));
    expect(onClose).not.toHaveBeenCalled();
    await user.click(
      within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Discard draft' }),
    );
    expect(onClose).toHaveBeenCalledOnce();
  });

  it('rejects a response containing a different source', async () => {
    vi.mocked(loadSourceChangeItem).mockResolvedValue({ ...bundle.strings[0], tmTextUnitId: 99 });
    const client = new QueryClient();
    render(
      <QueryClientProvider client={client}>
        <MemoryRouter>
          <SourceChangeBundleDialog tmTextUnitId={41} onClose={vi.fn()} />
        </MemoryRouter>
      </QueryClientProvider>,
    );
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('different source'));
    expect(screen.queryByLabelText('Replacement source')).not.toBeInTheDocument();
  });
});
