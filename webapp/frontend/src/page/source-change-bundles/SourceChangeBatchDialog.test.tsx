import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type * as ReactRouterDom from 'react-router-dom';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import type * as AiReviewApi from '../../api/ai-review';
import { requestAiReview } from '../../api/ai-review';
import { fetchLocales } from '../../api/locales';
import {
  exportSourceChangeSearch,
  finalizeSourceChangeReview,
  saveSourceChangeBundle,
  type SourceChangeBundle,
  type SourceChangeImport,
  type SourceChangeResult,
  type SourceChangeTranslationResult,
} from '../../api/source-change-bundles';
import { downloadBlob } from '../workbench/workbench-import-export';
import type { WorkbenchCollectionsState } from '../workbench/workbench-types';
import type * as SourceChangeBatch from './source-change-batch';
import { previewSourceChangeSearch, type SourceChangeBatchPreview } from './source-change-batch';
import { SourceChangeBatchDialog } from './SourceChangeBatchDialog';

const navigate = vi.hoisted(() => vi.fn());
vi.mock('react-router-dom', async (importActual) => ({
  ...(await importActual<typeof ReactRouterDom>()),
  useNavigate: () => navigate,
}));
vi.mock('../../api/source-change-bundles', () => ({
  exportSourceChangeSearch: vi.fn(),
  finalizeSourceChangeReview: vi.fn(),
  saveSourceChangeBundle: vi.fn(),
}));
vi.mock('../../api/ai-review', async (importActual) => ({
  ...(await importActual<typeof AiReviewApi>()),
  requestAiReview: vi.fn(),
}));
vi.mock('../../api/locales', () => ({ fetchLocales: vi.fn() }));
vi.mock('../workbench/workbench-import-export', () => ({ downloadBlob: vi.fn() }));
vi.mock('./source-change-batch', async (importActual) => ({
  ...(await importActual<typeof SourceChangeBatch>()),
  previewSourceChangeSearch: vi.fn(),
}));
const search = {
  repositoryIds: [1],
  localeTags: ['fr'],
  limit: 100,
  offset: 100,
  searchAttribute: 'target' as const,
  searchType: 'contains' as const,
  searchText: 'Enregistrement',
};
function source(id: number): SourceChangeBundle {
  return {
    itemId: `source-${id}`,
    tmTextUnitId: id,
    assetId: 1,
    assetPath: 'messages.json',
    repositoryName: 'sample-app',
    name: `message_${id}`,
    source: "Can't save",
    newSource: 'Can’t save',
    existingTranslationPolicy: 'KEEP_EXISTING',
    destinationFingerprint: `snapshot-source-${id}`,
    comment: null,
    pluralForm: null,
    pluralFormOther: null,
    translations: [
      {
        localeId: 2,
        locale: 'fr',
        tmTextUnitCurrentVariantId: id + 100,
        tmTextUnitVariantId: id + 200,
        target: 'Enregistrement impossible',
        targetComment: null,
        status: 'APPROVED',
        includedInLocalizedFile: true,
        updatePolicy: 'NORMAL',
        newTarget: 'Enregistrement impossible',
        decision: 'REUSE',
      },
    ],
  };
}
function translationResult(
  entry: SourceChangeBundle['translations'][number],
  overrides: Partial<SourceChangeTranslationResult> = {},
): SourceChangeTranslationResult {
  return {
    localeId: entry.localeId,
    locale: entry.locale,
    tmTextUnitId: null,
    tmTextUnitVariantId: null,
    action: entry.decision,
    target: entry.newTarget,
    status: entry.status,
    includedInLocalizedFile: entry.includedInLocalizedFile,
    ...overrides,
  };
}
function prepared(count: number, blocked = 0): SourceChangeBatchPreview {
  const strings = Array.from({ length: count }, (_, index) => source(index + 1));
  return {
    importId: 'batch-import',
    strings,
    scannedSources: count + 5,
    unchangedSources: 5,
    results: strings.map((item, index) => ({
      itemId: item.itemId,
      tmTextUnitId: item.tmTextUnitId,
      newTmTextUnitId: null,
      status: index < blocked ? 'CONFLICT' : 'PREVIEWED',
      destinationFingerprint: item.destinationFingerprint,
      destinationActive: false,
      error: index < blocked ? 'Source changed since the preview' : null,
      translations: [],
    })),
  };
}
function saved(request: SourceChangeImport): SourceChangeResult {
  return {
    importId: request.importId,
    dryRun: false,
    strings: request.strings.map((item) => ({
      itemId: item.itemId,
      tmTextUnitId: item.tmTextUnitId,
      newTmTextUnitId: item.tmTextUnitId + 1000,
      status: 'APPLIED',
      error: null,
      translations: [],
    })),
    reviewProject: { status: 'NONE', projectIds: [], error: null },
  };
}
function previewedOrSaved(request: SourceChangeImport): SourceChangeResult {
  return {
    ...saved(request),
    dryRun: request.dryRun,
    strings: request.strings.map((item) => ({
      itemId: item.itemId,
      tmTextUnitId: item.tmTextUnitId,
      newTmTextUnitId: request.dryRun ? null : 1001,
      status: request.dryRun ? 'PREVIEWED' : 'APPLIED',
      destinationFingerprint: 'reviewed-destination-snapshot',
      destinationActive: false,
      error: null,
      translations: item.translations.map((entry) =>
        translationResult(entry, {
          outcome: 'ADDED',
          updatePolicy: 'NORMAL',
          status: entry.statusPolicy === 'ACCEPTED' ? 'APPROVED' : 'REVIEW_NEEDED',
        }),
      ),
    })),
  };
}
function open() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const onClose = vi.fn();
  const ui = (currentSearch = search) => (
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <SourceChangeBatchDialog
          search={currentSearch}
          repositories={[{ id: 1, name: 'sample-app' }]}
          onClose={onClose}
        />
      </MemoryRouter>
    </QueryClientProvider>
  );
  const rendered = render(ui());
  return {
    user: userEvent.setup(),
    onClose,
    client,
    unmount: rendered.unmount,
    rerenderSearch: (currentSearch: typeof search) => rendered.rerender(ui(currentSearch)),
  };
}
beforeEach(() => {
  vi.resetAllMocks();
  localStorage.clear();
  vi.mocked(previewSourceChangeSearch).mockResolvedValue(prepared(205));
  vi.mocked(saveSourceChangeBundle).mockImplementation((request) =>
    Promise.resolve(saved(request)),
  );
  vi.mocked(finalizeSourceChangeReview).mockResolvedValue({
    status: 'CREATED',
    projectIds: [88],
    error: null,
  });
  vi.mocked(fetchLocales).mockResolvedValue([{ bcp47Tag: 'fr' }, { bcp47Tag: 'ja' }]);
});

describe('Workbench source-change batch dialog', () => {
  it.each(['replace', 'ai'] as const)(
    'reuses real %s prepared values through validation retry, metadata edits, Apply and uncertain retry',
    async (targetMode) => {
      const actual = await vi.importActual<typeof SourceChangeBatch>('./source-change-batch');
      vi.mocked(previewSourceChangeSearch).mockImplementation(actual.previewSourceChangeSearch);
      const original = source(1);
      original.source = 'Save data';
      original.newSource = 'Saave daataa';
      original.translations[0].target = 'Valider la page';
      original.translations[0].newTarget = 'Valider la page';
      vi.mocked(exportSourceChangeSearch).mockResolvedValue({
        bundle: {
          importId: 'prepared-value-import',
          dryRun: true,
          strings: [original],
          reviewProject: null,
        },
        nextCursor: null,
        scannedSources: 1,
        unchangedSources: 0,
      });
      const expectedTarget =
        targetMode === 'replace' ? 'Vaalider laa paage' : 'Enregistrer les données';
      vi.mocked(requestAiReview).mockResolvedValue({
        message: { role: 'assistant', content: 'Adapted the existing translation.' },
        suggestions: [
          {
            content: expectedTarget,
            statusRecommendation: 'ACCEPTED',
            statusExplanation: 'Accurate and natural after adaptation.',
          },
        ],
      });
      vi.mocked(saveSourceChangeBundle).mockImplementation((request) =>
        Promise.resolve(previewedOrSaved(request)),
      );
      const { user } = open();
      fireEvent.change(screen.getByLabelText('Find in source'), { target: { value: 'a' } });
      fireEvent.change(screen.getByLabelText('Replace with'), { target: { value: 'aa' } });
      await user.selectOptions(
        screen.getByRole('combobox', { name: 'Target translations' }),
        targetMode,
      );
      await waitFor(() =>
        expect(screen.getByRole('button', { name: 'Choose target locales' })).toBeEnabled(),
      );
      await user.click(screen.getByRole('button', { name: 'Choose target locales' }));
      await user.click(screen.getByRole('checkbox', { name: /French/ }));
      await user.click(screen.getByRole('button', { name: 'Choose target locales' }));
      vi.mocked(saveSourceChangeBundle).mockRejectedValueOnce(
        new Error('Preview validation unavailable'),
      );
      await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
      expect(await screen.findByRole('alert')).toHaveTextContent('Preview validation unavailable');
      const firstPrepared = structuredClone(vi.mocked(saveSourceChangeBundle).mock.calls[0][0]);
      expect(exportSourceChangeSearch).toHaveBeenCalledTimes(1);
      expect(requestAiReview).toHaveBeenCalledTimes(targetMode === 'ai' ? 1 : 0);
      await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
      const translation = await screen.findByRole('region', { name: 'fr translation' });
      expect(translation).toHaveTextContent('Added');
      expect(translation).toHaveTextContent('Accepted → To review');
      expect(
        within(translation).getByRole('region', { name: 'Proposed translation' }),
      ).toHaveTextContent(expectedTarget);
      expect(screen.getByRole('region', { name: 'Proposed source' })).toHaveTextContent(
        original.newSource,
      );
      expect(vi.mocked(saveSourceChangeBundle).mock.calls[1][0]).toEqual(firstPrepared);
      await user.click(screen.getByRole('button', { name: 'Edit setup' }));
      await user.selectOptions(
        screen.getByLabelText('When a translation already exists'),
        'OVERWRITE',
      );
      await user.selectOptions(
        screen.getByLabelText('Status for prepared translations'),
        targetMode === 'ai' ? 'AI' : 'ACCEPTED',
      );
      await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
      const revalidated = await screen.findByRole('region', { name: 'fr translation' });
      expect(revalidated).toHaveTextContent('Status: Accepted');
      if (targetMode === 'ai') {
        expect(revalidated).toHaveTextContent(
          'AI recommendation: Accepted. Accurate and natural after adaptation.',
        );
      }
      expect(
        within(revalidated).getByRole('region', { name: 'Proposed translation' }),
      ).toHaveTextContent(expectedTarget);
      const reviewed = structuredClone(vi.mocked(saveSourceChangeBundle).mock.calls[2][0]);
      expect(reviewed.strings[0].existingTranslationPolicy).toBe('OVERWRITE');
      expect(reviewed.strings[0].translations[0].statusPolicy).toBe('ACCEPTED');
      expect(JSON.stringify(reviewed)).not.toContain('statusRecommendation');
      expect(JSON.stringify(reviewed)).not.toContain('aiRecommendations');
      expect(reviewed.strings[0].newSource).toBe(firstPrepared.strings[0].newSource);
      expect(reviewed.strings[0].translations[0].newTarget).toBe(expectedTarget);
      expect(reviewed.strings[0].destinationFingerprint).toBeUndefined();
      expect(exportSourceChangeSearch).toHaveBeenCalledTimes(1);
      expect(requestAiReview).toHaveBeenCalledTimes(targetMode === 'ai' ? 1 : 0);
      vi.mocked(saveSourceChangeBundle).mockRejectedValueOnce(
        new Error('Response lost after submitting'),
      );
      await user.click(screen.getByRole('button', { name: 'Apply 1 ready sources' }));
      const expectedApply = {
        ...reviewed,
        dryRun: false,
        strings: reviewed.strings.map((item) => ({
          ...item,
          destinationFingerprint: 'reviewed-destination-snapshot',
        })),
      };
      expect(vi.mocked(saveSourceChangeBundle).mock.calls[3][0]).toEqual(expectedApply);
      await user.click(await screen.findByRole('button', { name: /Retry/ }));
      await screen.findByRole('heading', { name: 'Source changes prepared' });
      expect(
        vi.mocked(saveSourceChangeBundle).mock.calls.map(([request]) => request.dryRun),
      ).toEqual([true, true, true, false, false]);
      expect(vi.mocked(saveSourceChangeBundle).mock.calls[4][0]).toEqual(expectedApply);
      expect(vi.mocked(saveSourceChangeBundle).mock.calls[2][0]).toEqual(reviewed);
      expect(vi.mocked(saveSourceChangeBundle).mock.calls[0][0]).toEqual(firstPrepared);
      expect(previewSourceChangeSearch).toHaveBeenCalledTimes(3);
      expect(exportSourceChangeSearch).toHaveBeenCalledTimes(1);
      expect(requestAiReview).toHaveBeenCalledTimes(targetMode === 'ai' ? 1 : 0);
    },
  );

  it.each(['replacement', 'instructions', 'locale'] as const)(
    'prepares fresh values when the %s changes after an AI preview',
    async (setting) => {
      const actual = await vi.importActual<typeof SourceChangeBatch>('./source-change-batch');
      vi.mocked(previewSourceChangeSearch).mockImplementation(actual.previewSourceChangeSearch);
      vi.mocked(exportSourceChangeSearch).mockImplementation(({ find, replacement }) => {
        const original = source(1);
        original.newSource = original.source.split(find).join(replacement);
        original.translations.push({
          ...original.translations[0],
          localeId: 3,
          locale: 'ja',
          target: '保存できません',
          newTarget: '保存できません',
        });
        return Promise.resolve({
          bundle: {
            importId: 'fresh-preparation-import',
            dryRun: true,
            strings: [original],
            reviewProject: null,
          },
          nextCursor: null,
          scannedSources: 1,
          unchangedSources: 0,
        });
      });
      vi.mocked(requestAiReview)
        .mockResolvedValueOnce({
          message: { role: 'assistant', content: 'First adaptation.' },
          suggestions: [{ content: 'Première version' }],
        })
        .mockResolvedValueOnce({
          message: { role: 'assistant', content: 'Updated adaptation.' },
          suggestions: [{ content: setting === 'locale' ? '新しい訳文' : 'Nouvelle version' }],
        });
      vi.mocked(saveSourceChangeBundle).mockImplementation((request) =>
        Promise.resolve(previewedOrSaved(request)),
      );
      const { user } = open();
      await user.selectOptions(screen.getByRole('combobox', { name: 'Target translations' }), 'ai');
      await waitFor(() =>
        expect(screen.getByRole('button', { name: 'Choose target locales' })).toBeEnabled(),
      );
      await user.click(screen.getByRole('button', { name: 'Choose target locales' }));
      await user.click(screen.getByRole('checkbox', { name: /French/ }));
      await user.click(screen.getByRole('button', { name: 'Choose target locales' }));
      await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
      expect(await screen.findByRole('region', { name: 'fr translation' })).toHaveTextContent(
        'Première version',
      );
      await user.click(screen.getByRole('button', { name: 'Edit setup' }));
      if (setting === 'replacement') {
        fireEvent.change(screen.getByLabelText('Replace with'), { target: { value: '!' } });
      } else if (setting === 'instructions') {
        await user.type(
          screen.getByLabelText('AI adaptation instructions'),
          'Use a concise label.',
        );
      } else {
        await user.click(screen.getByRole('button', { name: 'Choose target locales' }));
        await user.click(screen.getByRole('checkbox', { name: /French/ }));
        await user.click(screen.getByRole('checkbox', { name: /Japanese/ }));
        await user.click(screen.getByRole('button', { name: 'Choose target locales' }));
      }
      await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
      const locale = setting === 'locale' ? 'ja' : 'fr';
      expect(
        await screen.findByRole('region', { name: `${locale} translation` }),
      ).toHaveTextContent(setting === 'locale' ? '新しい訳文' : 'Nouvelle version');
      expect(exportSourceChangeSearch).toHaveBeenCalledTimes(2);
      expect(requestAiReview).toHaveBeenCalledTimes(2);
      expect(vi.mocked(previewSourceChangeSearch).mock.calls[1][0].prepared).toBeUndefined();
      expect(vi.mocked(requestAiReview).mock.calls[1][0].localeTag).toBe(locale);
      if (setting === 'replacement') {
        expect(vi.mocked(exportSourceChangeSearch).mock.calls[1][0].replacement).toBe('!');
        expect(vi.mocked(requestAiReview).mock.calls[1][0].source).toBe('Can!t save');
      } else if (setting === 'instructions') {
        expect(vi.mocked(requestAiReview).mock.calls[1][0].messages[0].content).toContain(
          'Use a concise label.',
        );
      }
    },
  );

  it('keeps target translations by default without loading or selecting locales', () => {
    open();
    expect(screen.getByRole('combobox', { name: 'Target translations' })).toHaveValue('keep');
    expect(screen.getByRole('combobox', { name: 'When a translation already exists' })).toHaveValue(
      'KEEP_EXISTING',
    );
    expect(screen.queryByRole('button', { name: 'Choose target locales' })).not.toBeInTheDocument();
    expect(fetchLocales).not.toHaveBeenCalled();
    expect(screen.getByRole('combobox', { name: 'Status for prepared translations' })).toHaveValue(
      'KEEP',
    );
    expect(screen.queryByRole('option', { name: 'Let AI decide' })).not.toBeInTheDocument();
  });

  it('offers Let AI decide only for AI adaptation and resets it when switching modes', async () => {
    const { user } = open();
    await user.selectOptions(screen.getByLabelText('Target translations'), 'ai');
    expect(screen.getByLabelText('Status for prepared translations')).toHaveValue('NEEDS_REVIEW');
    await user.selectOptions(screen.getByLabelText('Status for prepared translations'), 'AI');
    expect(screen.getByText(/AI recommends Accepted or Needs review/)).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText('Target translations'), 'replace');
    expect(screen.queryByRole('option', { name: 'Let AI decide' })).not.toBeInTheDocument();
    expect(screen.getByLabelText('Status for prepared translations')).toHaveValue('NEEDS_REVIEW');
    await user.selectOptions(screen.getByLabelText('Target translations'), 'keep');
    expect(screen.getByLabelText('Status for prepared translations')).toHaveValue('KEEP');
  });

  it('captures destination policy before preview, invalidates changes, and freezes the apply retry', async () => {
    vi.mocked(previewSourceChangeSearch).mockImplementation((options) => {
      const batch = prepared(1);
      batch.strings[0].existingTranslationPolicy = options.existingTranslationPolicy;
      batch.strings[0].destinationFingerprint = `snapshot-${options.existingTranslationPolicy}`;
      return Promise.resolve(batch);
    });
    const { user } = open();
    await user.selectOptions(
      screen.getByLabelText('When a translation already exists'),
      'OVERWRITE',
    );
    expect(
      screen.getByText(/Overwrite changes existing translations, including those already in use/),
    ).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    expect(previewSourceChangeSearch).toHaveBeenCalledWith(
      expect.objectContaining({ existingTranslationPolicy: 'OVERWRITE' }),
    );
    await user.click(await screen.findByRole('button', { name: 'Edit setup' }));
    await user.selectOptions(
      screen.getByLabelText('When a translation already exists'),
      'KEEP_EXISTING',
    );
    expect(screen.queryByRole('button', { name: /^Apply / })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    await screen.findByRole('button', { name: 'Apply 1 ready sources' });
    vi.mocked(saveSourceChangeBundle).mockRejectedValueOnce(new Error('Connection interrupted'));
    await user.click(screen.getByRole('button', { name: 'Apply 1 ready sources' }));
    const request = vi.mocked(saveSourceChangeBundle).mock.lastCall?.[0];
    expect(request?.strings[0]).toMatchObject({
      existingTranslationPolicy: 'KEEP_EXISTING',
      destinationFingerprint: 'snapshot-KEEP_EXISTING',
    });
    await user.click(await screen.findByRole('button', { name: /Retry/ }));
    expect(saveSourceChangeBundle).toHaveBeenLastCalledWith(request);
  });

  it('shows actual kept targets and destination-to-prepared replacements with all outcomes', async () => {
    const batch = prepared(1);
    const base = batch.strings[0].translations[0];
    batch.strings[0].translations = [
      base,
      {
        ...base,
        localeId: 3,
        locale: 'es',
        target: 'Texto donante',
        newTarget: 'Texto preparado',
        decision: 'REPLACE',
      },
      { ...base, localeId: 4, locale: 'de' },
      { ...base, localeId: 5, locale: 'it', target: null, newTarget: null, decision: 'SKIP' },
    ];
    batch.results[0].destinationActive = true;
    batch.results[0].translations = batch.strings[0].translations.map((entry, index) =>
      translationResult(
        entry,
        index === 0
          ? {
              outcome: 'KEPT',
              existingTarget: 'Traduction existante',
              target: 'Traduction existante',
              existingStatus: 'REVIEW_NEEDED',
              status: 'REVIEW_NEEDED',
              existingIncludedInLocalizedFile: true,
              existingUpdatePolicy: 'PRESERVE',
              updatePolicy: 'PRESERVE',
            }
          : index === 1
            ? {
                outcome: 'REPLACED',
                existingTarget: 'Texto existente',
                existingStatus: 'REVIEW_NEEDED',
                existingIncludedInLocalizedFile: true,
                existingUpdatePolicy: 'NORMAL',
                updatePolicy: 'NORMAL',
              }
            : index === 2
              ? { outcome: 'ADDED', updatePolicy: 'NORMAL' }
              : {
                  outcome: 'SKIPPED',
                  target: null,
                  status: null,
                  existingTarget: 'Testo esistente',
                },
      ),
    );
    vi.mocked(previewSourceChangeSearch).mockResolvedValue(batch);
    const { user } = open();
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    const article = await screen.findByRole('article', { name: 'Source #1' });
    expect(article).toHaveTextContent('This replacement source is already active');
    const kept = within(article).getByRole('region', { name: 'fr translation' });
    expect(kept).toHaveTextContent('Kept');
    expect(kept).toHaveTextContent('Status: To review');
    expect(kept).toHaveTextContent('Preserve · kept unchanged');
    expect(kept).toHaveTextContent('Traduction existante');
    expect(kept).not.toHaveTextContent(base.target!);
    const replaced = within(article).getByRole('region', { name: 'es translation' });
    expect(replaced).toHaveTextContent('Replaced');
    expect(replaced).toHaveTextContent('To review → Accepted');
    expect(
      within(replaced).getByRole('region', { name: 'Existing translation' }),
    ).toHaveTextContent('Texto existente');
    expect(
      within(replaced).getByRole('region', { name: 'Proposed translation' }),
    ).toHaveTextContent('Texto preparado');
    expect(replaced).not.toHaveTextContent('Texto donante');
    await user.click(
      within(article).getByText('2 other translations · 0 kept · 1 added · 1 skipped'),
    );
    expect(within(article).getByRole('region', { name: 'de translation' })).toHaveTextContent(
      'Added',
    );
    expect(within(article).getByRole('region', { name: 'it translation' })).toHaveTextContent(
      'Skipped',
    );
    expect(within(article).getByRole('region', { name: 'it translation' })).toHaveTextContent(
      'Existing translation stays unchanged.',
    );
    expect(within(article).getByRole('region', { name: 'it translation' })).toHaveTextContent(
      'Testo esistente',
    );
    expect(screen.getByRole('region', { name: 'Batch preview summary' })).toHaveTextContent(
      '1 kept · 1 added · 1 replaced · 1 skipped',
    );
  });

  it.each([
    {
      status: 'APPROVED' as const,
      includedInLocalizedFile: true,
      label: 'Accepted',
      output: 'Included in output',
    },
    {
      status: 'TRANSLATION_NEEDED' as const,
      includedInLocalizedFile: false,
      label: 'Rejected',
      output: 'Excluded from output',
    },
  ])(
    'shows a same-text replacement whose resulting status is $label',
    async ({ status, includedInLocalizedFile, label, output }) => {
      const batch = prepared(1);
      const entry = batch.strings[0].translations[0];
      entry.newTarget = 'Traduction existante';
      batch.results[0].translations = [
        translationResult(entry, {
          outcome: 'REPLACED',
          existingTarget: entry.newTarget,
          existingStatus: 'REVIEW_NEEDED',
          existingIncludedInLocalizedFile: true,
          existingUpdatePolicy: 'NORMAL',
          updatePolicy: 'NORMAL',
          status,
          includedInLocalizedFile,
        }),
      ];
      vi.mocked(previewSourceChangeSearch).mockResolvedValue(batch);
      const { user } = open();
      await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
      const preview = await screen.findByRole('region', { name: 'fr translation' });
      expect(preview).toBeVisible();
      expect(preview).toHaveTextContent('Replaced');
      expect(preview).toHaveTextContent(`To review → ${label}`);
      expect(preview).toHaveTextContent(output);
      expect(preview).toHaveTextContent(entry.newTarget);
      expect(preview).not.toHaveTextContent(entry.target!);
      expect(preview.querySelector('ins, del')).toBeNull();
    },
  );

  it('requires an explicit locale selection for same-target replacement and freezes it in preview', async () => {
    vi.mocked(previewSourceChangeSearch).mockResolvedValue(prepared(1));
    const { user } = open();
    await user.selectOptions(
      screen.getByRole('combobox', { name: 'Target translations' }),
      'replace',
    );
    expect(screen.getByRole('button', { name: 'Preview all matching sources' })).toBeDisabled();
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Choose target locales' })).toBeEnabled(),
    );
    await user.click(screen.getByRole('button', { name: 'Choose target locales' }));
    await user.click(screen.getByRole('checkbox', { name: /French/ }));
    await user.click(screen.getByRole('button', { name: 'Choose target locales' }));
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    expect(previewSourceChangeSearch).toHaveBeenCalledWith(
      expect.objectContaining({
        targetMode: 'replace',
        targetStatus: 'NEEDS_REVIEW',
        targetLocales: ['fr'],
        aiInstructions: undefined,
      }),
    );
    expect(await screen.findByLabelText('Replacement and review settings')).toHaveTextContent(
      'Same target replacement: fr',
    );
    await user.click(screen.getByRole('button', { name: 'Edit setup' }));
    await user.selectOptions(screen.getByRole('combobox', { name: 'Target translations' }), 'keep');
    expect(screen.queryByRole('button', { name: /^Apply / })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    expect(vi.mocked(previewSourceChangeSearch).mock.lastCall?.[0].targetMode).toBe('keep');
    expect(vi.mocked(previewSourceChangeSearch).mock.lastCall?.[0].targetStatus).toBe('KEEP');
  });

  it('passes optional AI instructions and cancels an unfinished preview on close', async () => {
    vi.mocked(previewSourceChangeSearch).mockReturnValueOnce(new Promise(() => {}));
    const { user, onClose, unmount } = open();
    await user.selectOptions(screen.getByRole('combobox', { name: 'Target translations' }), 'ai');
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Choose target locales' })).toBeEnabled(),
    );
    await user.click(screen.getByRole('button', { name: 'Choose target locales' }));
    await user.click(screen.getByRole('checkbox', { name: /Japanese/ }));
    await user.click(screen.getByRole('button', { name: 'Choose target locales' }));
    await user.type(
      screen.getByLabelText('AI adaptation instructions'),
      'Keep the new product name untranslated.',
    );
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    const options = vi.mocked(previewSourceChangeSearch).mock.lastCall?.[0];
    expect(options).toEqual(
      expect.objectContaining({
        targetMode: 'ai',
        targetStatus: 'NEEDS_REVIEW',
        targetLocales: ['ja'],
        aiInstructions: 'Keep the new product name untranslated.',
      }),
    );
    expect(options?.signal?.aborted).toBe(false);
    act(() => {
      options?.onProgress?.({ phase: 'Adapting translations with AI', completed: 1, total: 3 });
    });
    expect(screen.getByRole('status')).toHaveTextContent('Adapting translations with AI: 1 / 3');
    await user.click(screen.getByRole('button', { name: 'Close' }));
    expect(onClose).toHaveBeenCalledOnce();
    unmount();
    expect(options?.signal?.aborted).toBe(true);
  });

  it('allows overriding the prepared status and invalidates the preview when it changes', async () => {
    vi.mocked(previewSourceChangeSearch).mockResolvedValue(prepared(1));
    const { user } = open();
    await user.selectOptions(
      screen.getByRole('combobox', { name: 'Status for prepared translations' }),
      'ACCEPTED',
    );
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    expect(previewSourceChangeSearch).toHaveBeenCalledWith(
      expect.objectContaining({ targetMode: 'keep', targetStatus: 'ACCEPTED' }),
    );
    expect(await screen.findByLabelText('Replacement and review settings')).toHaveTextContent(
      'Status: Accepted',
    );
    await user.click(screen.getByRole('button', { name: 'Edit setup' }));
    await user.selectOptions(
      screen.getByRole('combobox', { name: 'Status for prepared translations' }),
      'NEEDS_REVIEW',
    );
    expect(screen.queryByRole('button', { name: /^Apply / })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    expect(vi.mocked(previewSourceChangeSearch).mock.lastCall?.[0].targetStatus).toBe(
      'NEEDS_REVIEW',
    );
  });

  it.each(['NEEDS_REVIEW', 'AI'] as const)(
    'shows %s status changes and failed integrity checks without blocking the source',
    async (statusChoice) => {
      const batch = prepared(1);
      const base = batch.strings[0].translations[0];
      batch.strings[0].source = "Save {name}'s file";
      batch.strings[0].newSource = 'Save {name}’s file';
      batch.strings[0].translations = [
        {
          ...base,
          target: 'Enregistrer le fichier de {name}',
          newTarget: 'Enregistrer le fichier de {name}',
        },
        { ...base, localeId: 3, locale: 'ja', target: '保存する', newTarget: '保存する' },
        {
          ...base,
          localeId: 4,
          locale: 'de',
          target: 'Datei von {name} speichern',
          newTarget: 'Datei von {name} speichern',
        },
      ];
      batch.results[0].translations = batch.strings[0].translations.map((entry) =>
        translationResult(
          entry,
          entry.locale === 'fr'
            ? { status: 'REVIEW_NEEDED' }
            : entry.locale === 'ja'
              ? {
                  status: 'TRANSLATION_NEEDED',
                  includedInLocalizedFile: false,
                  integrityError: 'Missing required placeholder: {name}',
                }
              : {},
        ),
      );
      vi.mocked(previewSourceChangeSearch).mockResolvedValue(batch);
      const { user } = open();
      if (statusChoice === 'AI') {
        batch.aiRecommendations = {
          '["source-1",2]': { status: 'NEEDS_REVIEW' },
          '["source-1",3]': { status: 'ACCEPTED', explanation: 'The wording is natural.' },
        };
        await user.selectOptions(screen.getByLabelText('Target translations'), 'ai');
        await waitFor(() =>
          expect(screen.getByRole('button', { name: 'Choose target locales' })).toBeEnabled(),
        );
        await user.click(screen.getByRole('button', { name: 'Choose target locales' }));
        await user.click(screen.getByRole('checkbox', { name: /French/ }));
        await user.click(screen.getByRole('checkbox', { name: /Japanese/ }));
        await user.click(screen.getByRole('button', { name: 'Choose target locales' }));
      }
      await user.selectOptions(
        screen.getByRole('combobox', { name: 'Status for prepared translations' }),
        statusChoice,
      );
      await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
      const article = await screen.findByRole('article', { name: 'Source #1' });
      const changedStatus = within(article).getByRole('region', { name: 'fr translation' });
      expect(changedStatus).toBeVisible();
      expect(changedStatus).toHaveTextContent('Accepted → To review');
      expect(changedStatus).toHaveTextContent('Enregistrer le fichier de {name}');
      const rejected = within(article).getByRole('region', { name: 'ja translation' });
      expect(rejected).toBeVisible();
      expect(rejected).toHaveTextContent('Accepted → Rejected');
      if (statusChoice === 'AI')
        expect(rejected).toHaveTextContent('AI recommendation: Accepted. The wording is natural.');
      expect(within(rejected).getByRole('alert')).toHaveTextContent(
        'Missing required placeholder: {name}',
      );
      expect(
        within(article).getByRole('region', { name: 'de translation', hidden: true }),
      ).not.toBeVisible();
      const summary = screen.getByRole('region', { name: 'Batch preview summary' });
      expect(summary).toHaveTextContent('1 ready · 0 blocked');
      expect(summary).toHaveTextContent('1 rejected');
      expect(summary).toHaveTextContent('Their source changes can still be applied.');
      await user.click(screen.getByRole('button', { name: 'Apply 1 ready sources' }));
      expect(saveSourceChangeBundle).toHaveBeenCalledOnce();
    },
  );

  it('shows Configure, Review and Apply steps with only the current action available', async () => {
    let resolvePreview!: (value: SourceChangeBatchPreview) => void;
    const pending = new Promise<SourceChangeBatchPreview>((resolve) => {
      resolvePreview = resolve;
    });
    vi.mocked(previewSourceChangeSearch).mockReturnValueOnce(pending);
    const { user } = open();
    const workflow = within(screen.getByRole('list', { name: 'Source change workflow' }));
    expect(workflow.getByText('Configure')).toHaveAttribute('aria-current', 'step');
    expect(screen.queryByRole('button', { name: /^Apply \d/ })).not.toBeInTheDocument();
    expect(screen.getByText(/Nothing is saved until Apply/)).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    expect(workflow.getByText('Review')).toHaveAttribute('aria-current', 'step');
    expect(screen.getByRole('button', { name: 'Building preview…' })).toBeDisabled();
    expect(screen.getByRole('status')).toHaveTextContent('Scanning all matching sources');
    expect(screen.queryByRole('button', { name: /^Apply \d/ })).not.toBeInTheDocument();
    await act(async () => {
      resolvePreview(prepared(2));
      await pending;
    });
    expect(screen.getByRole('button', { name: 'Apply 2 ready sources' })).toBeEnabled();
    expect(
      screen.queryByRole('button', { name: 'Preview all matching sources' }),
    ).not.toBeInTheDocument();
    expect(screen.queryByRole('status')).not.toBeInTheDocument();
    expect(saveSourceChangeBundle).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: 'Apply 2 ready sources' }));
    await screen.findByRole('heading', { name: 'Source changes prepared' });
    expect(workflow.getByText('Apply')).toHaveAttribute('aria-current', 'step');
  });

  it('returns to Configure after preview failure and lets the user retry without writing', async () => {
    vi.mocked(previewSourceChangeSearch)
      .mockRejectedValueOnce(new Error('Preview request interrupted'))
      .mockResolvedValueOnce(prepared(2));
    const { user } = open();
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Preview request interrupted');
    expect(
      within(screen.getByRole('list', { name: 'Source change workflow' })).getByText('Configure'),
    ).toHaveAttribute('aria-current', 'step');
    expect(screen.queryByRole('button', { name: /^Apply \d/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('status')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    await screen.findByRole('heading', { name: 'Review source changes' });
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Apply 2 ready sources' })).toBeEnabled();
    expect(saveSourceChangeBundle).not.toHaveBeenCalled();
  });

  it('explains a fully blocked preview instead of offering Apply zero sources', async () => {
    vi.mocked(previewSourceChangeSearch).mockResolvedValue(prepared(2, 2));
    const { user } = open();
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    await screen.findByRole('heading', { name: 'Review source changes' });
    expect(screen.getByText(/No source changes are ready to apply/)).toBeVisible();
    expect(screen.queryByRole('button', { name: /^Apply \d/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('checkbox', { name: /Exclude/ })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Edit setup' })).toBeEnabled();
  });

  it('freezes the search and applies all 205 sources before opening normal review setup with a separate replacement collection', async () => {
    const existingCollection = {
      id: 'existing',
      name: 'My saved collection',
      entries: [{ tmTextUnitId: 900, repositoryId: 1 }],
      updatedAt: 1,
    };
    localStorage.setItem(
      'workbench.collections.v1',
      JSON.stringify({
        collections: [existingCollection],
        activeCollectionId: existingCollection.id,
      }),
    );
    const { user, rerenderSearch, client, onClose } = open();
    rerenderSearch({ ...search, repositoryIds: [99], searchText: 'different search' });
    expect(screen.getByLabelText('Find in source')).toHaveValue("'");
    expect(screen.getByLabelText('Replace with')).toHaveValue('’');
    await user.click(screen.getByLabelText('Open review setup after applying'));
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    await screen.findByText('210 distinct sources matched the search');
    expect(previewSourceChangeSearch).toHaveBeenCalledWith(
      expect.objectContaining({ search, find: "'", replacement: '’' }),
    );
    expect(screen.getByText('Showing 1–25 of 205 changed sources')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Next sources' }));
    expect(screen.getByText('Showing 26–50 of 205 changed sources')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Apply 205 ready sources' }));
    await waitFor(() => expect(navigate).toHaveBeenCalledTimes(1));
    expect(
      vi.mocked(saveSourceChangeBundle).mock.calls.map(([request]) => request.strings.length),
    ).toEqual([100, 100, 5]);
    expect(
      vi
        .mocked(saveSourceChangeBundle)
        .mock.calls.every(
          ([request]) =>
            !request.dryRun &&
            request.reviewProject === null &&
            request.importId === 'batch-import',
        ),
    ).toBe(true);
    expect(finalizeSourceChangeReview).not.toHaveBeenCalled();
    const collections = client.getQueryData<WorkbenchCollectionsState>(['workbench-collections'])!;
    expect(collections.collections).toHaveLength(2);
    expect(collections.collections.find((item) => item.id === 'existing')).toEqual(
      existingCollection,
    );
    const created = collections.collections.find((item) => item.id !== 'existing')!;
    expect(created.entries).toEqual(
      Array.from({ length: 205 }, (_, index) => ({
        tmTextUnitId: index + 1001,
        repositoryId: 1,
      })),
    );
    expect(navigate).toHaveBeenCalledWith('/review-projects/new', {
      state: {
        collectionId: created.id,
        collectionName: 'Source changes',
        repositoryIds: [1],
        tmTextUnitIds: created.entries.map((entry) => entry.tmTextUnitId),
        sourceMode: 'TEXT_UNITS',
        statusFilter: 'ALL',
        defaultName: 'Review · Source changes',
      },
    });
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(
      screen.getByText(
        '205 / 205 selected sources prepared. 0 conflicts or failed source changes.',
      ),
    ).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Edit setup' })).toBeDisabled();
    expect(screen.queryByLabelText('Find in source')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Download prepared batch' }));
    await user.click(screen.getByRole('button', { name: 'Download receipt' }));
    expect(downloadBlob).toHaveBeenCalledTimes(2);
    const manifestBlob = vi.mocked(downloadBlob).mock.calls[0][0];
    const manifestJson = await new Promise<string>((resolve, reject) => {
      const reader = new FileReader();
      reader.onload = () =>
        typeof reader.result === 'string'
          ? resolve(reader.result)
          : reject(new Error('Expected JSON text'));
      reader.readAsText(manifestBlob);
    });
    const manifest = JSON.parse(manifestJson) as {
      bundles: SourceChangeImport[];
      requests?: unknown;
      itemIds: string[];
      changedSources: number;
      targetMode: string;
      targetStatus: string;
      targetLocales: string[];
    };
    expect(manifest.bundles.map((entry) => entry.strings.length)).toEqual([100, 100, 5]);
    expect(manifest.requests).toBeUndefined();
    expect(manifest.itemIds).toHaveLength(205);
    expect(manifest.changedSources).toBe(205);
    expect(manifest.targetMode).toBe('keep');
    expect(manifest.targetStatus).toBe('KEEP');
    expect(manifest.targetLocales).toEqual([]);
  });

  it('shows source and changed target diffs immediately while keeping other translations collapsed', async () => {
    const batch = prepared(1);
    const longText = `Don't change the context. ${'A long paragraph with context. '.repeat(30)}Can't save the final sentence.`;
    batch.strings[0] = {
      ...batch.strings[0],
      name: longText,
      source: longText,
      newSource: longText.replace(/'/g, '’'),
      translations: [
        ...batch.strings[0].translations,
        {
          ...batch.strings[0].translations[0],
          localeId: 3,
          locale: 'es',
          target: 'Guardar',
          newTarget: 'Guardar ahora',
          decision: 'REPLACE',
        },
        {
          ...batch.strings[0].translations[0],
          localeId: 4,
          locale: 'ja',
          target: null,
          newTarget: null,
          status: null,
          decision: 'SKIP',
        },
        {
          ...batch.strings[0].translations[0],
          localeId: 5,
          locale: 'de',
          target: 'Speichern',
          newTarget: 'Speichern',
          updatePolicy: 'READ_ONLY',
          decision: 'REUSE',
        },
      ],
    };
    batch.results[0].translations = batch.strings[0].translations.map((entry) =>
      translationResult(
        entry,
        entry.decision === 'REPLACE'
          ? { status: 'REVIEW_NEEDED', includedInLocalizedFile: true }
          : {},
      ),
    );
    vi.mocked(previewSourceChangeSearch).mockResolvedValue(batch);
    const { user } = open();
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    const article = await screen.findByRole('article', { name: 'Source #1' });
    expect(article.closest('details')).toBeNull();
    const current = within(article).getByRole('region', { name: 'Current source' });
    const proposed = within(article).getByRole('region', { name: 'Proposed source' });
    expect(current).toBeVisible();
    expect(current).toHaveTextContent(longText);
    expect(proposed).toHaveTextContent(longText.replace(/'/g, '’'));
    expect(Array.from(current.querySelectorAll('del'), (element) => element.textContent)).toEqual([
      "'",
      "'",
    ]);
    expect(Array.from(proposed.querySelectorAll('ins'), (element) => element.textContent)).toEqual([
      '’',
      '’',
    ]);
    expect(screen.queryByLabelText('Find in source')).not.toBeInTheDocument();
    expect(within(article).getByRole('region', { name: 'es translation' })).toBeVisible();
    expect(
      within(article).getByRole('region', { name: 'fr translation', hidden: true }),
    ).not.toBeVisible();
    await user.click(within(article).getByText('3 other translations · 2 keep · 1 skip'));
    expect(within(article).getByRole('region', { name: 'fr translation' })).toBeVisible();
    const translation = within(article).getByRole('region', { name: 'fr translation' });
    expect(translation).toHaveTextContent('Enregistrement impossible');
    expect(translation).toHaveTextContent('Keep translation');
    expect(translation).toHaveTextContent('Accepted');
    expect(translation).toBeVisible();
    const replacement = within(article).getByRole('region', { name: 'es translation' });
    expect(replacement).toHaveTextContent('Adapt translation');
    expect(replacement).toHaveTextContent('Accepted → To review');
    expect(
      within(replacement).getByRole('region', { name: 'Current translation' }),
    ).toHaveTextContent('Guardar');
    expect(
      within(replacement).getByRole('region', { name: 'Proposed translation' }),
    ).toHaveTextContent('Guardar ahora');
    expect(within(article).getByRole('region', { name: 'ja translation' })).toHaveTextContent(
      'No translation changes for this locale.',
    );
    const protectedTranslation = within(article).getByRole('region', { name: 'de translation' });
    expect(protectedTranslation).toHaveTextContent('Read-only · copied unchanged');
    expect(protectedTranslation).toHaveTextContent('Keep translation');
    expect(protectedTranslation).toHaveTextContent('Speichern');
    expect(saveSourceChangeBundle).not.toHaveBeenCalled();
  });

  it('filters blocked and ready sources across pages without changing apply membership', async () => {
    vi.mocked(previewSourceChangeSearch).mockResolvedValue(prepared(30, 2));
    const { user } = open();
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    await screen.findByRole('article', { name: 'Source #1' });
    expect(screen.getAllByRole('article')).toHaveLength(25);
    expect(
      within(screen.getByRole('article', { name: 'Source #1' })).getByText(
        'Source changed since the preview',
      ),
    ).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Next sources' }));
    expect(screen.getAllByRole('article')).toHaveLength(5);
    expect(screen.queryByRole('article', { name: 'Source #1' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Blocked (2)' }));
    expect(screen.getAllByRole('article')).toHaveLength(2);
    expect(screen.getByRole('button', { name: 'Previous sources' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Next sources' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Ready (28)' }));
    expect(screen.getAllByRole('article')).toHaveLength(25);
    expect(screen.getByRole('article', { name: 'Source #3' })).toBeVisible();
    expect(screen.queryByRole('article', { name: 'Source #1' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Apply 28 ready sources' })).toBeDisabled();
    await user.click(
      screen.getByLabelText('Exclude 2 blocked sources and apply only the 28 ready sources'),
    );
    await user.click(screen.getByRole('button', { name: 'Apply 28 ready sources' }));
    await screen.findByText(
      '28 / 28 selected sources prepared. 0 conflicts or failed source changes.',
    );
    expect(vi.mocked(saveSourceChangeBundle).mock.lastCall?.[0].strings).toHaveLength(28);
    await user.click(screen.getByRole('button', { name: 'Applied (28)' }));
    expect(screen.getAllByRole('article')).toHaveLength(25);
    expect(screen.getByRole('article', { name: 'Source #3' })).toHaveTextContent('Applied');
    await user.click(screen.getByRole('button', { name: 'Blocked (2)' }));
    expect(screen.getByRole('article', { name: 'Source #1' })).toHaveTextContent('Excluded');
  });

  it('requires explicit exclusion of blocked sources and never writes them', async () => {
    vi.mocked(previewSourceChangeSearch).mockResolvedValue(prepared(3, 1));
    const { user } = open();
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    await screen.findByText('2 ready · 1 blocked · 5 unchanged');
    expect(screen.getByRole('button', { name: 'Apply 2 ready sources' })).toBeDisabled();
    await user.click(
      screen.getByLabelText('Exclude 1 blocked sources and apply only the 2 ready sources'),
    );
    await user.click(screen.getByRole('button', { name: 'Apply 2 ready sources' }));
    await screen.findByText(
      '2 / 2 selected sources prepared. 0 conflicts or failed source changes.',
    );
    expect(
      vi.mocked(saveSourceChangeBundle).mock.lastCall?.[0].strings.map((item) => item.tmTextUnitId),
    ).toEqual([2, 3]);
    expect(finalizeSourceChangeReview).not.toHaveBeenCalled();
  });

  it('retries an uncertain chunk with identical payload and retains successful earlier chunks', async () => {
    const { user } = open();
    await user.click(screen.getByLabelText('Open review setup after applying'));
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    await screen.findByText('210 distinct sources matched the search');
    vi.mocked(saveSourceChangeBundle)
      .mockImplementationOnce((request) => Promise.resolve(saved(request)))
      .mockRejectedValueOnce(new Error('Connection interrupted'));
    await user.click(screen.getByRole('button', { name: 'Apply 205 ready sources' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Connection interrupted');
    const interruptedRequest = vi.mocked(saveSourceChangeBundle).mock.calls[1][0];
    expect(finalizeSourceChangeReview).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: 'Edit setup' })).toBeDisabled();
    expect(screen.queryByLabelText('Replace with')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retry remaining batch' }));
    await waitFor(() => expect(navigate).toHaveBeenCalledTimes(1));
    expect(vi.mocked(saveSourceChangeBundle).mock.calls[2][0]).toEqual(interruptedRequest);
    expect(
      vi
        .mocked(saveSourceChangeBundle)
        .mock.calls.map(([request]) => request.strings[0].tmTextUnitId),
    ).toEqual([1, 101, 101, 201]);
  });

  it('defers collection and review setup for source conflicts and retries unchanged chunk membership', async () => {
    vi.mocked(previewSourceChangeSearch).mockResolvedValue(prepared(2));
    const { user } = open();
    await user.click(screen.getByLabelText('Open review setup after applying'));
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    await screen.findByText('7 distinct sources matched the search');
    vi.mocked(saveSourceChangeBundle).mockImplementationOnce((request) => {
      const result = saved(request);
      result.strings[1] = {
        ...result.strings[1],
        status: 'CONFLICT',
        error: 'Translation changed since preview',
      };
      return Promise.resolve(result);
    });
    await user.click(screen.getByRole('button', { name: 'Apply 2 ready sources' }));
    await screen.findByText('Review setup opens after all 2 selected sources are prepared.');
    expect(navigate).not.toHaveBeenCalled();
    expect(localStorage.getItem('workbench.collections.v1')).toBeNull();
    expect(finalizeSourceChangeReview).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: 'Retry remaining batch' }));
    await waitFor(() => expect(navigate).toHaveBeenCalledTimes(1));
    expect(vi.mocked(saveSourceChangeBundle).mock.calls[1][0]).toEqual(
      vi.mocked(saveSourceChangeBundle).mock.calls[0][0],
    );
  });

  it('leaves review configuration and limits to the standard review page', async () => {
    vi.mocked(previewSourceChangeSearch).mockResolvedValue(prepared(10_001));
    const { user } = open();
    await user.click(screen.getByLabelText('Open review setup after applying'));
    expect(screen.queryByLabelText('Project name')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Review locales')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Review team')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Due date')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    await screen.findByText('10006 distinct sources matched the search');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Apply 10001 ready sources' })).toBeEnabled();
    expect(saveSourceChangeBundle).not.toHaveBeenCalled();
    expect(navigate).not.toHaveBeenCalled();
    expect(localStorage.getItem('workbench.collections.v1')).toBeNull();
  });

  it('retries failed navigation without applying sources again or duplicating the collection', async () => {
    vi.mocked(previewSourceChangeSearch).mockResolvedValue(prepared(2));
    navigate.mockRejectedValueOnce(new Error('Could not open review setup'));
    const { user, client, onClose } = open();
    await user.click(screen.getByLabelText('Open review setup after applying'));
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    await screen.findByRole('button', { name: 'Apply 2 ready sources' });
    await user.click(screen.getByRole('button', { name: 'Apply 2 ready sources' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not open review setup');
    const firstState = client.getQueryData<WorkbenchCollectionsState>(['workbench-collections'])!;
    expect(firstState.collections).toHaveLength(1);
    expect(onClose).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: 'Open review setup' }));
    await waitFor(() => expect(navigate).toHaveBeenCalledTimes(2));
    expect(saveSourceChangeBundle).toHaveBeenCalledTimes(1);
    expect(client.getQueryData(['workbench-collections'])).toEqual(firstState);
    expect(navigate.mock.calls[1]).toEqual(navigate.mock.calls[0]);
    expect(finalizeSourceChangeReview).not.toHaveBeenCalled();
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it('deduplicates replacement IDs from replayed sources in the new collection', async () => {
    vi.mocked(previewSourceChangeSearch).mockResolvedValue(prepared(2));
    vi.mocked(saveSourceChangeBundle).mockImplementation((request) =>
      Promise.resolve({
        ...saved(request),
        strings: saved(request).strings.map((item) => ({
          ...item,
          status: 'REPLAYED',
          newTmTextUnitId: 1001,
        })),
      }),
    );
    const { user, client } = open();
    await user.click(screen.getByLabelText('Open review setup after applying'));
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    await screen.findByRole('button', { name: 'Apply 2 ready sources' });
    await user.click(screen.getByRole('button', { name: 'Apply 2 ready sources' }));
    await waitFor(() => expect(navigate).toHaveBeenCalledTimes(1));
    const state = client.getQueryData<WorkbenchCollectionsState>(['workbench-collections'])!;
    expect(state.collections[0].entries).toEqual([{ tmTextUnitId: 1001, repositoryId: 1 }]);
  });

  it('invalidates all preview results when the transformation or review options change', async () => {
    const { user } = open();
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    await screen.findByText('210 distinct sources matched the search');
    await user.click(screen.getByRole('button', { name: 'Edit setup' }));
    expect(screen.queryByRole('article')).not.toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('Replace with'), { target: { value: 'different' } });
    expect(screen.queryByText('210 distinct sources matched the search')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Apply \d/ })).not.toBeInTheDocument();
    expect(
      within(screen.getByRole('list', { name: 'Source change workflow' })).getByText('Configure'),
    ).toHaveAttribute('aria-current', 'step');
    await user.click(screen.getByRole('button', { name: 'Preview all matching sources' }));
    await screen.findByText('210 distinct sources matched the search');
    await user.click(screen.getByRole('button', { name: 'Edit setup' }));
    expect(screen.getByLabelText('Replace with')).toHaveValue('different');
    await user.click(screen.getByLabelText('Open review setup after applying'));
    expect(screen.queryByText('210 distinct sources matched the search')).not.toBeInTheDocument();
    expect(navigate).not.toHaveBeenCalled();
    expect(saveSourceChangeBundle).not.toHaveBeenCalled();
  });
});
