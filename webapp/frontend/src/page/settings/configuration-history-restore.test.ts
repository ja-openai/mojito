// @vitest-environment node
import { describe, expect, it } from 'vitest';

import type { ConfigurationHistoryItem } from '../../api/configuration-history';
import {
  getHistoryRestore,
  getIntegrityConfigurationRestore,
} from './configuration-history-restore';

function entry(
  before: Record<string, unknown>,
  after: Record<string, unknown>,
  action = 'SETTINGS_UPDATED',
): ConfigurationHistoryItem {
  return { id: 12, createdDate: '2026-01-01T00:00:00Z', createdBy: null, action, before, after };
}

describe('configuration history restoration', () => {
  it('restores only changed fields from a partial event', () => {
    const result = getHistoryRestore(
      entry({ contextMode: 'ASSET' }, { contextMode: 'NONE' }, 'TRANSLATION_CONTEXT_UPDATED'),
      7,
    );
    expect(result).toEqual({ values: { contextMode: 'ASSET' } });
    expect(result.values).not.toHaveProperty('targetLocaleTags');
    expect(result.values).not.toHaveProperty('generationExcludedLocaleTags');
  });

  it('leaves unchanged fields out of a complete form snapshot', () => {
    const before = {
      targetLocaleTags: ['fr'],
      effectiveTargetLocaleTags: ['fr'],
      contextMode: 'ASSET',
      generationExcludedLocaleTags: null,
      effectiveGenerationExcludedLocaleTags: ['ja'],
    };
    expect(getHistoryRestore(entry(before, { ...before, contextMode: 'NONE' }), 7)).toEqual({
      values: { contextMode: 'ASSET' },
    });
  });

  it.each([
    ['targetLocaleTags', 'TARGET_LOCALES_UPDATED'],
    ['generationExcludedLocaleTags', 'GENERATION_EXCLUSIONS_UPDATED'],
  ])('distinguishes inherited and explicitly empty %s lists', (field, action) => {
    const inheritance = getHistoryRestore(entry({ [field]: null }, { [field]: [] }, action), 7);
    expect(inheritance.values).toEqual({ [field]: null });
    expect(inheritance.note).toContain('current defaults, not the historical effective values');
    const explicitEmpty = getHistoryRestore(entry({ [field]: [] }, { [field]: null }, action), 7);
    expect(explicitEmpty.values).toEqual({ [field]: [] });
    if (field === 'targetLocaleTags') expect(explicitEmpty.note).toContain('Re-added locales use');
    else expect(explicitEmpty.note).toBeUndefined();
  });

  it('restores null context using its current default', () => {
    const result = getHistoryRestore(entry({ contextMode: null }, { contextMode: 'ASSET' }), 7);
    expect(result.values).toEqual({ contextMode: null });
    expect(result.note).toContain('current defaults');
  });

  it('restores inherited target changes as an explicit prior effective list', () => {
    const result = getHistoryRestore(
      entry(
        { targetLocaleTags: null, effectiveTargetLocaleTags: ['fr'] },
        { targetLocaleTags: null, effectiveTargetLocaleTags: ['ja'] },
        'GLOBAL_LOCALES_INHERITED',
      ),
      7,
    );
    expect(result.values).toEqual({ targetLocaleTags: ['fr'] });
    expect(result.note).toContain(
      'Translation locales will use an explicit list and stop following the global list.',
    );
    expect(result.note).toContain('previous locale-specific settings are not restored');
  });

  it('restores inherited generation changes as an explicit prior empty list', () => {
    const result = getHistoryRestore(
      entry(
        { generationExcludedLocaleTags: null, effectiveGenerationExcludedLocaleTags: [] },
        { generationExcludedLocaleTags: null, effectiveGenerationExcludedLocaleTags: ['ja'] },
        'GLOBAL_GENERATION_EXCLUSIONS_INHERITED',
      ),
      7,
    );
    expect(result.values).toEqual({ generationExcludedLocaleTags: [] });
    expect(result.note).toContain(
      'Generation exclusions will use an explicit list and stop following the global list.',
    );
    expect(result.note).not.toContain('parent');
  });

  it('restores changed inheritance to null instead of the old effective target list', () => {
    const result = getHistoryRestore(
      entry(
        { targetLocaleTags: null, effectiveTargetLocaleTags: ['fr'] },
        { targetLocaleTags: ['ja'], effectiveTargetLocaleTags: ['ja'] },
      ),
      7,
    );
    expect(result.values).toEqual({ targetLocaleTags: null });
    expect(result.note).toContain('current defaults, not the historical effective values');
    expect(result.note).toContain(
      'Re-added locales use their default parent and full-translation requirement',
    );
  });

  it('restores repository bulk adoption from its own before snapshot', () => {
    const result = getHistoryRestore(
      entry(
        { targetLocaleTags: ['fr'], effectiveTargetLocaleTags: ['fr'] },
        { targetLocaleTags: null, effectiveTargetLocaleTags: ['fr', 'ja'] },
        'GLOBAL_LOCALES_APPLIED',
      ),
      7,
    );
    expect(result.values).toEqual({ targetLocaleTags: ['fr'] });
    expect(result.note).toContain('previous locale-specific settings are not restored');
  });

  it('restores the saved global list without treating an empty list as inheritance', () => {
    const result = getHistoryRestore(
      entry({ targetLocaleTags: [] }, { targetLocaleTags: ['fr'] }, 'GLOBAL_LOCALES_UPDATED'),
    );
    expect(result.values).toEqual({ targetLocaleTags: [] });
    expect(result.note).toContain('Re-added locales use');
  });

  it('ignores locale ordering and duplicates when finding changed editable fields', () => {
    const result = getHistoryRestore(
      entry(
        {
          targetLocaleTags: ['fr', 'ja', 'fr'],
          contextMode: 'ASSET',
          generationExcludedLocaleTags: ['de', 'fr'],
        },
        {
          targetLocaleTags: ['ja', 'fr'],
          contextMode: 'NONE',
          generationExcludedLocaleTags: ['fr', 'de', 'de'],
        },
      ),
      7,
    );
    expect(result).toEqual({ values: { contextMode: 'ASSET' } });
  });

  it('compares override and effective lists as sets when validating consistency', () => {
    const result = getHistoryRestore(
      entry(
        { targetLocaleTags: ['fr', 'ja'], effectiveTargetLocaleTags: ['ja', 'fr', 'fr'] },
        { targetLocaleTags: ['de'], effectiveTargetLocaleTags: ['de', 'de'] },
      ),
      7,
    );
    expect(result.values).toEqual({ targetLocaleTags: ['fr', 'ja'] });
    expect(result.unavailableReason).toBeUndefined();
  });

  it.each([
    ['targetLocaleTags', 'effectiveTargetLocaleTags', 'GLOBAL_LOCALES_INHERITED'],
    [
      'generationExcludedLocaleTags',
      'effectiveGenerationExcludedLocaleTags',
      'GLOBAL_GENERATION_EXCLUSIONS_INHERITED',
    ],
  ])(
    'does not pin inherited %s when only effective list ordering changed',
    (field, effectiveField, action) => {
      const result = getHistoryRestore(
        entry(
          { [field]: null, [effectiveField]: ['fr', 'ja', 'fr'] },
          { [field]: null, [effectiveField]: ['ja', 'fr'] },
          action,
        ),
        7,
      );
      expect(result.values).toEqual({});
      expect(result.unavailableReason).toBeTruthy();
    },
  );

  it('does not restore a global change that only reordered or duplicated locales', () => {
    const result = getHistoryRestore(
      entry(
        { targetLocaleTags: ['fr', 'ja', 'fr'] },
        { targetLocaleTags: ['ja', 'fr'] },
        'GLOBAL_LOCALES_UPDATED',
      ),
    );
    expect(result.values).toEqual({});
    expect(result.unavailableReason).toBeTruthy();
  });

  it('always explains target locale metadata limits because the current list may differ from history', () => {
    for (const before of [null, [], ['fr']]) {
      const result = getHistoryRestore(
        entry({ targetLocaleTags: before }, { targetLocaleTags: ['fr', 'ja'] }),
        7,
      );
      expect(result.note).toContain(
        'Re-added locales use their default parent and full-translation requirement; previous locale-specific settings are not restored.',
      );
    }
  });

  it('does not restore global bulk summaries that lack old repository overrides', () => {
    const result = getHistoryRestore(
      entry(
        { repositoryIds: [], targetLocaleTags: ['fr'] },
        { repositoryIds: [7], targetLocaleTags: ['fr'] },
        'GLOBAL_LOCALES_APPLIED',
      ),
    );
    expect(result.values).toEqual({});
    expect(result.unavailableReason).toContain('affected repository');
    expect(result.unavailableReason).toBe(
      'Restore this bulk change from each affected repository’s history.',
    );
  });

  it.each([
    [{}, { targetLocaleTags: [] }],
    [{ contextMode: 'ASSET' }, {}],
    [{ effectiveTargetLocaleTags: ['fr'] }, { effectiveTargetLocaleTags: ['ja'] }],
    [{ targetLocaleTags: null, effectiveTargetLocaleTags: ['fr'] }, { targetLocaleTags: null }],
    [{ targetLocaleTags: 'fr' }, { targetLocaleTags: [] }],
    [{ targetLocaleTags: [7] }, { targetLocaleTags: [] }],
    [{ targetLocaleTags: [''] }, { targetLocaleTags: [] }],
    [{ targetLocaleTags: [' fr'] }, { targetLocaleTags: [] }],
    [
      { targetLocaleTags: [], effectiveTargetLocaleTags: null },
      { targetLocaleTags: null, effectiveTargetLocaleTags: [] },
    ],
    [
      { targetLocaleTags: ['fr'], effectiveTargetLocaleTags: ['ja'] },
      { targetLocaleTags: [], effectiveTargetLocaleTags: [] },
    ],
    [{ contextMode: 'UNKNOWN' }, { contextMode: 'NONE' }],
    [{ contextMode: [] }, { contextMode: 'NONE' }],
  ])('rejects malformed or incomplete snapshots without a partial restoration', (before, after) => {
    const result = getHistoryRestore(entry(before, after), 7);
    expect(result.values).toEqual({});
    expect(result.unavailableReason).toBeTruthy();
  });

  it('rejects the whole restoration when one changed section is malformed', () => {
    const result = getHistoryRestore(
      entry(
        { targetLocaleTags: ['fr'], contextMode: 'ASSET' },
        { targetLocaleTags: [], contextMode: 'UNKNOWN' },
      ),
      7,
    );
    expect(result.values).toEqual({});
    expect(result.unavailableReason).toBeTruthy();
  });

  it.each([null, { before: null, after: {} }, { before: {}, after: [] }])(
    'rejects malformed snapshot objects',
    (item) => {
      const result = getHistoryRestore(item as unknown as ConfigurationHistoryItem, 7);
      expect(result.values).toEqual({});
      expect(result.unavailableReason).toBeTruthy();
    },
  );

  it.each(['USAGES', 'ASSET', 'ID_PREFIX', 'NONE'])('accepts the %s context mode', (mode) => {
    expect(
      getHistoryRestore(entry({ contextMode: mode }, { contextMode: null }), 7).values,
    ).toEqual({ contextMode: mode });
  });

  it('rejects unknown actions and unchanged snapshots', () => {
    for (const item of [
      entry({ contextMode: 'ASSET' }, { contextMode: 'NONE' }, 'UNKNOWN_ACTION'),
      entry({ targetLocaleTags: [] }, { targetLocaleTags: [] }),
      entry({ otherSetting: 1 }, { otherSetting: 2 }),
    ]) {
      expect(getHistoryRestore(item, 7).values).toEqual({});
      expect(getHistoryRestore(item, 7).unavailableReason).toBeTruthy();
    }
  });

  it('does not reinterpret repository events as global list changes', () => {
    const result = getHistoryRestore(entry({ targetLocaleTags: ['fr'] }, { targetLocaleTags: [] }));
    expect(result.values).toEqual({});
    expect(result.unavailableReason).toBeTruthy();
  });

  it('returns independent arrays so editing the draft cannot mutate history', () => {
    const before = { targetLocaleTags: ['fr'] };
    const result = getHistoryRestore(entry(before, { targetLocaleTags: [] }), 7);
    result.values.targetLocaleTags?.push('ja');
    expect(before.targetLocaleTags).toEqual(['fr']);
  });

  it.each([null, 4])(
    'restores integrity assignment %s without changing unrelated settings',
    (configurationId) => {
      const result = getHistoryRestore(
        entry(
          { integrityCheckerConfigurationId: configurationId },
          { integrityCheckerConfigurationId: 7 },
        ),
        2,
      );
      expect(result.values).toEqual({ integrityCheckers: { configurationId } });
      expect(result.note).toContain('current rules');
    },
  );

  it.each([0, -1, '4', 1.5])('rejects invalid integrity configuration ID %s', (configurationId) => {
    const result = getHistoryRestore(
      entry(
        { integrityCheckerConfigurationId: configurationId },
        { integrityCheckerConfigurationId: null },
      ),
      2,
    );
    expect(result.values).toEqual({});
    expect(result.unavailableReason).toContain('invalid integrity');
  });

  it('does not reset an integrity assignment from an older entry lacking that field', () => {
    expect(
      getHistoryRestore(entry({ contextMode: 'ASSET' }, { contextMode: 'NONE' }), 2).values,
    ).toEqual({ contextMode: 'ASSET' });
  });

  it('directs shared rule restoration to the configuration history', () => {
    const result = getHistoryRestore(
      entry(
        { integrityCheckerConfigurationId: 7, integrityCheckerRules: [] },
        {
          integrityCheckerConfigurationId: 7,
          integrityCheckerRules: [{ assetExtension: 'json', integrityCheckerType: 'FORMATJS' }],
        },
        'INTEGRITY_CONFIGURATION_UPDATED',
      ),
      2,
    );
    expect(result.values).toEqual({});
    expect(result.unavailableReason).toContain('named integrity configuration');
  });
});

describe('named integrity configuration restoration', () => {
  const rule = { assetExtension: 'json', integrityCheckerType: 'FORMATJS' };
  it('restores only changed rules and makes independent draft objects', () => {
    const result = getIntegrityConfigurationRestore(
      entry(
        { name: 'website', rules: [rule] },
        { name: 'website', rules: [] },
        'INTEGRITY_CONFIGURATION_UPDATED',
      ),
    );
    expect(result.values).toEqual({ rules: [rule] });
    expect(result.note).toContain('every repository');
    result.values.rules![0].assetExtension = 'properties';
    expect(rule.assetExtension).toBe('json');
  });

  it('ignores rule ordering and restores only a renamed configuration', () => {
    const other = { assetExtension: 'properties', integrityCheckerType: 'DOLLAR_TEMPLATE' };
    expect(
      getIntegrityConfigurationRestore(
        entry(
          { name: 'previous', rules: [rule, other] },
          { name: 'current', rules: [other, rule] },
          'INTEGRITY_CONFIGURATION_UPDATED',
        ),
      ).values,
    ).toEqual({ name: 'previous' });
  });

  it('does not turn creation or incomplete snapshots into an empty checker list', () => {
    for (const item of [
      entry({}, { name: 'website', rules: [rule] }, 'INTEGRITY_CONFIGURATION_CREATED'),
      entry({ name: 'website' }, { name: 'website', rules: [] }, 'INTEGRITY_CONFIGURATION_UPDATED'),
      entry(
        { name: 'website', rules: ['FORMATJS'] },
        { name: 'website', rules: [] },
        'INTEGRITY_CONFIGURATION_UPDATED',
      ),
    ]) {
      const result = getIntegrityConfigurationRestore(item);
      expect(result.values).toEqual({});
      expect(result.unavailableReason).toBeTruthy();
    }
  });
});
