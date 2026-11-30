import { beforeEach, describe, expect, it, vi } from 'vitest';

import type * as AiReviewApi from '../../api/ai-review';
import { requestAiReview } from '../../api/ai-review';
import {
  saveSourceChangeBundle,
  type SourceChangeBundle,
  type SourceChangeItem,
  type SourceChangeSaveResult,
  type SourceChangeTranslation,
} from '../../api/source-change-bundles';
import {
  previewSourceChangeSearch,
  sourceChangeChunks,
  sourceChangeRecommendationKey,
} from './source-change-batch';
import type * as SourceChangeSearch from './source-change-search';
import { findSourceChanges } from './source-change-search';

vi.mock('../../api/ai-review', async (original) => ({
  ...(await original<typeof AiReviewApi>()),
  requestAiReview: vi.fn(),
}));
vi.mock('./source-change-search', async (original) => ({
  ...(await original<typeof SourceChangeSearch>()),
  findSourceChanges: vi.fn(),
}));
vi.mock('../../api/source-change-bundles', () => ({
  saveSourceChangeBundle: vi.fn(),
}));
const search = { repositoryIds: [1], localeTags: ['fr'], limit: 100, statusFilter: 'TRANSLATED' };
function source(id: number): SourceChangeItem {
  return {
    itemId: `source-${id}`,
    tmTextUnitId: id,
    assetId: 1,
    assetPath: 'messages.json',
    repositoryName: 'sample-app',
    name: `message_${id}`,
    source: "Can't save",
    newSource: 'Can’t save',
    comment: null,
    pluralForm: null,
    pluralFormOther: null,
    translations: [],
  };
}
function bundle(strings: SourceChangeItem[]): SourceChangeBundle {
  return { importId: 'batch-import', dryRun: true, strings };
}
function result(request: SourceChangeBundle): SourceChangeSaveResult {
  return {
    importId: request.importId,
    dryRun: request.dryRun,
    strings: request.strings.map((item) => ({
      itemId: item.itemId,
      tmTextUnitId: item.tmTextUnitId,
      newTmTextUnitId: null,
      status: 'PREVIEWED',
      translations: [],
      error: null,
    })),
  };
}
function run(options: Partial<Parameters<typeof previewSourceChangeSearch>[0]> = {}) {
  return previewSourceChangeSearch({
    search,
    repositories: [],
    find: "'",
    replacement: '’',
    onProgress: vi.fn(),
    isCancelled: () => false,
    ...options,
  });
}
beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(saveSourceChangeBundle).mockImplementation((request) =>
    Promise.resolve(result(request)),
  );
});

function translation(
  locale: string,
  target: string | null,
  overrides: Partial<SourceChangeTranslation> = {},
): SourceChangeTranslation {
  return {
    localeId: 10,
    locale,
    tmTextUnitCurrentVariantId: target === null ? null : 20,
    tmTextUnitVariantId: target === null ? null : 30,
    target,
    newTarget: target,
    targetComment: null,
    status: target === null ? null : 'APPROVED',
    includedInLocalizedFile: true,
    decision: target === null ? 'SKIP' : 'REUSE',
    ...overrides,
  };
}

function mockMatchingSources(strings: SourceChangeItem[]) {
  vi.mocked(findSourceChanges).mockResolvedValue({
    strings,
    scannedSources: strings.length,
    unchangedSources: 0,
  });
}

describe('optional target adaptation', () => {
  it.each(['ACCEPTED', 'NEEDS_REVIEW', undefined, 'unrecognized'] as const)(
    'uses a concrete conservative status for AI recommendation %s, even when target text is unchanged',
    async (recommendation) => {
      const original = { ...source(1), translations: [translation('fr', 'Prêt')] };
      mockMatchingSources([original]);
      vi.mocked(requestAiReview).mockResolvedValue({
        message: { role: 'assistant', content: 'No wording change needed.' },
        suggestions: [
          {
            content: 'Prêt',
            statusRecommendation:
              recommendation as AiReviewApi.AiReviewSuggestion['statusRecommendation'],
            statusExplanation: 'Assessed the prepared translation against the changed source.',
          },
        ],
      });
      const preview = await run({ targetMode: 'ai', targetLocales: ['fr'], targetStatus: 'AI' });
      const expected = recommendation === 'ACCEPTED' ? 'ACCEPTED' : 'NEEDS_REVIEW';
      expect(preview.strings[0].translations[0]).toEqual({
        ...original.translations[0],
        decision: 'REUSE',
        statusPolicy: expected,
      });
      expect(preview.aiRecommendations?.[sourceChangeRecommendationKey('source-1', 10)]).toEqual({
        status: expected,
        explanation: 'Assessed the prepared translation against the changed source.',
      });
      const request = vi.mocked(saveSourceChangeBundle).mock.calls[0][0];
      expect(request.strings[0].translations[0].statusPolicy).toBe(expected);
      expect(JSON.stringify(request)).not.toContain('statusRecommendation');
      expect(JSON.stringify(request)).not.toContain('aiRecommendations');
    },
  );

  it('collects recommendations with other status choices and reuses them without regenerating targets', async () => {
    const original = {
      ...source(1),
      translations: [
        translation('fr', 'Prêt'),
        translation('de', 'Bereit', { localeId: 11 }),
        translation('fr-CA', 'Prêt', {
          localeId: 12,
          statusPolicy: 'KEEP',
        }),
        translation('fr-BE', 'Prêt', {
          localeId: 13,
          statusPolicy: 'KEEP',
        }),
        translation('ja', '', { localeId: 14 }),
      ],
    };
    mockMatchingSources([original]);
    vi.mocked(requestAiReview).mockResolvedValue({
      message: { role: 'assistant', content: 'No wording change needed.' },
      suggestions: [{ content: 'Prêt', statusRecommendation: 'ACCEPTED' }],
    });
    const settings = { targetMode: 'ai' as const, targetLocales: ['fr', 'ja'] };
    const prepared = await run({ ...settings, targetStatus: 'NEEDS_REVIEW' });
    expect(prepared.strings[0].translations[0].statusPolicy).toBe('NEEDS_REVIEW');
    const decided = await run({ ...settings, targetStatus: 'AI', prepared });
    expect(decided.strings[0].translations[0].statusPolicy).toBe('ACCEPTED');
    expect(decided.strings[0].translations.slice(1, 4)).toEqual(original.translations.slice(1, 4));
    expect(decided.strings[0].translations[4].statusPolicy).toBe('NEEDS_REVIEW');
    const kept = await run({ ...settings, targetStatus: 'KEEP', prepared: decided });
    expect(kept.strings[0].translations[0].statusPolicy).toBe('KEEP');
    expect(kept.strings[0].translations[0].newTarget).toBe('Prêt');
    expect(prepared.strings[0].translations[0].statusPolicy).toBe('NEEDS_REVIEW');
    expect(decided.strings[0].translations[0].statusPolicy).toBe('ACCEPTED');
    expect(requestAiReview).toHaveBeenCalledTimes(1);
    expect(findSourceChanges).toHaveBeenCalledTimes(1);
  });

  it('does not allow AI status outside adaptation mode', async () => {
    await expect(run({ targetStatus: 'AI' })).rejects.toThrow('only with AI adaptation');
    expect(findSourceChanges).not.toHaveBeenCalled();
  });

  it('keeps existing targets by default without AI requests', async () => {
    const original = { ...source(1), translations: [translation('fr', "C'est prêt")] };
    mockMatchingSources([original]);
    const preview = await run();
    expect(preview.strings[0]).toEqual({
      ...original,
      translations: [{ ...original.translations[0], statusPolicy: 'KEEP' }],
    });
    expect(requestAiReview).not.toHaveBeenCalled();
  });

  it('replaces literal text only in selected editable locales and preserves the export baselines', async () => {
    const original = {
      ...source(1),
      translations: [
        translation('fr', "C'est l'heure"),
        translation('it', "È l'ora"),
        translation('de', 'Bereit'),
        translation('fr-CA', "C'est prêt", { decision: 'REUSE' }),
        translation('fr-BE', null),
      ],
    };
    mockMatchingSources([original]);
    const preview = await run({
      targetMode: 'replace',
      targetLocales: ['fr', 'de', 'fr-BE'],
      replacement: '$&',
    });
    const targets = preview.strings[0].translations;
    expect(targets[0]).toEqual({
      ...original.translations[0],
      newTarget: 'C$&est l$&heure',
      decision: 'REPLACE',
      statusPolicy: 'NEEDS_REVIEW',
    });
    expect(targets[1]).toEqual(original.translations[1]);
    expect(targets[2]).toEqual({ ...original.translations[2], statusPolicy: 'NEEDS_REVIEW' });
    expect(targets.slice(3)).toEqual(original.translations.slice(3));
    expect(original.translations[0].newTarget).toBe("C'est l'heure");
    expect(saveSourceChangeBundle).toHaveBeenCalledWith(
      expect.objectContaining({
        dryRun: true,
        strings: preview.strings,
      }),
      { signal: undefined },
    );
    expect(requestAiReview).not.toHaveBeenCalled();
  });

  it('uses old/new source and existing target for locale-aware AI adaptation', async () => {
    const original = {
      ...source(1),
      source: 'Open Cedar Notes',
      newSource: 'Open Meadow Notes',
      translations: [translation('fr', 'Ouvrir Notes de cèdre')],
    };
    mockMatchingSources([original]);
    vi.mocked(requestAiReview).mockResolvedValue({
      message: { role: 'assistant', content: 'Updated the product name.' },
      suggestions: [{ content: 'Ouvrir Meadow Notes' }],
    });
    const controller = new AbortController();
    const preview = await run({
      targetMode: 'ai',
      targetLocales: ['fr'],
      aiInstructions: 'Keep Meadow Notes untranslated.',
      signal: controller.signal,
    });
    expect(requestAiReview).toHaveBeenCalledWith(
      expect.objectContaining({
        source: original.newSource,
        target: original.translations[0].target,
        localeTag: 'fr',
        reviewStyle: 'corrections_only',
        requestType: 'manual',
        surface: 'source_change_batch',
      }),
      { signal: controller.signal },
    );
    const request = vi.mocked(requestAiReview).mock.calls[0][0];
    expect(request.tmTextUnitId).toBeUndefined();
    expect(request.messages[0].role).toBe('user');
    expect(request.messages[0].content).toContain('Open Cedar Notes');
    expect(request.messages[0].content).toContain('Keep Meadow Notes untranslated.');
    expect(preview.strings[0].translations[0]).toMatchObject({
      target: 'Ouvrir Notes de cèdre',
      newTarget: 'Ouvrir Meadow Notes',
      decision: 'REPLACE',
    });
  });

  it('keeps an unchanged AI target and blocks a source with no AI suggestion instead of silently reusing', async () => {
    mockMatchingSources(
      [1, 2].map((id) => ({ ...source(id), translations: [translation('fr', 'Prêt')] })),
    );
    vi.mocked(requestAiReview)
      .mockResolvedValueOnce({
        message: { role: 'assistant', content: 'No edit needed.' },
        suggestions: [{ content: 'Prêt' }],
      })
      .mockResolvedValueOnce({
        message: { role: 'assistant', content: 'Unable to adapt.' },
        suggestions: [],
      });
    const preview = await run({ targetMode: 'ai', targetLocales: ['fr'] });
    expect(preview.strings[0].translations[0]).toMatchObject({
      newTarget: 'Prêt',
      decision: 'REUSE',
      status: 'APPROVED',
      statusPolicy: 'NEEDS_REVIEW',
    });
    expect(preview.results).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ itemId: 'source-1', status: 'PREVIEWED' }),
        expect.objectContaining({
          itemId: 'source-2',
          status: 'INVALID',
        }),
      ]),
    );
    expect(preview.results.find((item) => item.itemId === 'source-2')?.error).toContain(
      'no target suggestion',
    );
    expect(
      vi.mocked(saveSourceChangeBundle).mock.calls[0][0].strings.map((item) => item.itemId),
    ).toEqual(['source-1']);
  });

  it('limits AI submissions and stops queued targets when cancelled', async () => {
    mockMatchingSources(
      [1, 2, 3].map((id) => ({ ...source(id), translations: [translation('fr', 'Prêt')] })),
    );
    const controller = new AbortController();
    const finishes: Array<() => void> = [];
    vi.mocked(requestAiReview).mockImplementation(
      () =>
        new Promise((resolve) => {
          finishes.push(() =>
            resolve({
              message: { role: 'assistant', content: 'Done.' },
              suggestions: [{ content: 'Prêt' }],
            }),
          );
        }),
    );
    const pending = run({
      targetMode: 'ai',
      targetLocales: ['fr'],
      signal: controller.signal,
    }).catch((error: unknown) => error);
    await vi.waitFor(() => expect(requestAiReview).toHaveBeenCalledTimes(2));
    controller.abort();
    finishes.forEach((finish) => finish());
    expect(await pending).toEqual(expect.objectContaining({ message: 'Preview cancelled.' }));
    expect(requestAiReview).toHaveBeenCalledTimes(2);
    expect(saveSourceChangeBundle).not.toHaveBeenCalled();
  });

  it('requires an explicit locale scope for target edits', async () => {
    await expect(run({ targetMode: 'replace' })).rejects.toThrow(
      'Choose at least one target locale',
    );
    expect(findSourceChanges).not.toHaveBeenCalled();
  });

  it('applies a chosen status to retained targets without altering the original snapshot', async () => {
    const original = {
      ...source(1),
      translations: [translation('fr', 'Prêt'), translation('it', 'Pronto')],
    };
    mockMatchingSources([original]);
    const preview = await run({ targetStatus: 'NEEDS_REVIEW' });
    expect(
      preview.strings[0].translations.every((entry) => entry.statusPolicy === 'NEEDS_REVIEW'),
    ).toBe(true);
    expect(
      original.translations.every(
        (entry) => entry.statusPolicy === undefined && entry.status === 'APPROVED',
      ),
    ).toBe(true);
  });

  it.each(['KEEP', 'ACCEPTED'] as const)(
    'honors explicit %s status only in selected target locales',
    async (targetStatus) => {
      const original = {
        ...source(1),
        translations: [translation('fr', "C'est prêt"), translation('it', 'Pronto')],
      };
      mockMatchingSources([original]);
      const preview = await run({ targetMode: 'replace', targetLocales: ['fr'], targetStatus });
      expect(preview.strings[0].translations[0]).toMatchObject({
        newTarget: 'C’est prêt',
        decision: 'REPLACE',
        statusPolicy: targetStatus,
      });
      expect(preview.strings[0].translations[1]).toEqual(original.translations[1]);
    },
  );

  it('keeps blank existing targets out of AI generation', async () => {
    mockMatchingSources([
      { ...source(1), translations: [translation('fr', 'Prêt'), translation('it', '  ')] },
    ]);
    vi.mocked(requestAiReview).mockResolvedValue({
      message: { role: 'assistant', content: 'No edit needed.' },
      suggestions: [{ content: 'Prêt' }],
    });
    const preview = await run({ targetMode: 'ai', targetLocales: ['fr', 'it'] });
    expect(requestAiReview).toHaveBeenCalledTimes(1);
    expect(preview.strings[0].translations[1]).toMatchObject({
      target: '  ',
      newTarget: '  ',
      decision: 'REUSE',
    });
  });

  it('prepares an all-blank target selection without asking AI to translate from scratch', async () => {
    mockMatchingSources([{ ...source(1), translations: [translation('fr', '  ')] }]);
    const preview = await run({ targetMode: 'ai', targetLocales: ['fr'] });
    expect(requestAiReview).not.toHaveBeenCalled();
    expect(preview.strings[0].translations[0]).toMatchObject({
      newTarget: '  ',
      decision: 'REUSE',
      statusPolicy: 'NEEDS_REVIEW',
    });
    expect(preview.results[0].status).toBe('PREVIEWED');
    expect(saveSourceChangeBundle).toHaveBeenCalledOnce();
  });
});

describe('Workbench source-change search preparation', () => {
  function sourceWithLargeTranslations(id: number, localeCount: number): SourceChangeItem {
    const target = 'a'.repeat(100_000);
    return {
      ...source(id),
      translations: Array.from({ length: localeCount }, (_, index) =>
        translation(`fr-x-${index}`, target, { localeId: index + 1 }),
      ),
    };
  }

  it('splits valid sources at the request character limit for preview and apply', async () => {
    const strings = [
      sourceWithLargeTranslations(1, 10),
      sourceWithLargeTranslations(2, 10),
      source(3),
    ];
    mockMatchingSources(strings);
    const preview = await run();
    const ids = (request: SourceChangeBundle) => request.strings.map((item) => item.tmTextUnitId);
    expect(vi.mocked(saveSourceChangeBundle).mock.calls.map(([request]) => ids(request))).toEqual([
      [1],
      [2, 3],
    ]);
    expect(sourceChangeChunks(preview.importId, preview.strings, false).map(ids)).toEqual([
      [1],
      [2, 3],
    ]);
  });

  it('blocks an oversized source while previewing other sources in the same search', async () => {
    const strings = [source(1), sourceWithLargeTranslations(2, 20), source(3)];
    mockMatchingSources(strings);
    const preview = await run();
    const oversized = preview.results.find((item) => item.tmTextUnitId === 2);
    expect(oversized?.status).toBe('INVALID');
    expect(oversized?.error).toContain('4,000,000-character request limit');
    expect(vi.mocked(saveSourceChangeBundle).mock.calls).toHaveLength(1);
    expect(
      vi.mocked(saveSourceChangeBundle).mock.calls[0][0].strings.map((item) => item.tmTextUnitId),
    ).toEqual([1, 3]);
  });

  it('reports completed previews while later requests are pending and bounds apply to the same size', async () => {
    const strings = Array.from({ length: 11 }, (_, index) => source(index + 1));
    mockMatchingSources(strings);
    const onProgress = vi.fn();
    let finishSecond!: (value: SourceChangeSaveResult) => void;
    vi.mocked(saveSourceChangeBundle)
      .mockImplementationOnce((request) => Promise.resolve(result(request)))
      .mockImplementationOnce(() => new Promise((resolve) => (finishSecond = resolve)));
    const pending = run({ onProgress });
    await vi.waitFor(() => expect(saveSourceChangeBundle).toHaveBeenCalledTimes(2));
    expect(onProgress).toHaveBeenLastCalledWith({
      phase: 'Preparing source previews',
      completed: 5,
      total: 11,
    });
    finishSecond(result(vi.mocked(saveSourceChangeBundle).mock.calls[1][0]));
    expect((await pending).results).toHaveLength(11);
    expect(onProgress).toHaveBeenLastCalledWith({
      phase: 'Preview complete',
      completed: 11,
      total: 11,
    });
    expect(
      vi.mocked(saveSourceChangeBundle).mock.calls.map(([request]) => request.strings.length),
    ).toEqual([5, 5, 1]);
    expect(
      sourceChangeChunks('apply-import', strings, false).map((request) => request.strings.length),
    ).toEqual([5, 5, 1]);
  });

  it('cancels an in-flight preview request and does not send the remaining chunks', async () => {
    mockMatchingSources(Array.from({ length: 6 }, (_, index) => source(index + 1)));
    const controller = new AbortController();
    vi.mocked(saveSourceChangeBundle).mockImplementation(
      (_request, options) =>
        new Promise((_resolve, reject) => {
          options!.signal!.addEventListener('abort', () =>
            reject(new DOMException('Preview cancelled.', 'AbortError')),
          );
        }),
    );
    const pending = run({ signal: controller.signal }).catch((error: unknown) => error);
    await vi.waitFor(() => expect(saveSourceChangeBundle).toHaveBeenCalledTimes(1));
    expect(findSourceChanges).toHaveBeenCalledWith(
      expect.objectContaining({ signal: controller.signal }),
    );
    controller.abort();
    expect(await pending).toEqual(expect.objectContaining({ name: 'AbortError' }));
    expect(saveSourceChangeBundle).toHaveBeenCalledTimes(1);
  });

  it('rejects incomplete preview responses', async () => {
    vi.mocked(findSourceChanges).mockResolvedValue({
      strings: [source(1), source(2)],
      scannedSources: 2,
      unchangedSources: 0,
    });
    vi.mocked(saveSourceChangeBundle).mockResolvedValue(result(bundle([source(1)])));
    await expect(run()).rejects.toThrow('incomplete or different batch');
  });

  it('stops between calls when the preview is cancelled', async () => {
    await expect(
      previewSourceChangeSearch({
        search,
        repositories: [],
        find: "'",
        replacement: '’',
        onProgress: vi.fn(),
        isCancelled: () => true,
      }),
    ).rejects.toThrow('cancelled');
    expect(findSourceChanges).not.toHaveBeenCalled();
  });
});
