import type { ConfigurationHistoryItem } from '../../api/configuration-history';
import type {
  IntegrityCheckerConfigurationUpdate,
  IntegrityCheckerRule,
} from '../../api/integrity-checker-configurations';
import type { RepositorySettingsUpdate } from '../../api/repository-settings';

export type ConfigurationRestore = Partial<RepositorySettingsUpdate>;

const repositoryActions = new Set([
  'SETTINGS_UPDATED',
  'TARGET_LOCALES_UPDATED',
  'TRANSLATION_CONTEXT_UPDATED',
  'GENERATION_EXCLUSIONS_UPDATED',
  'GLOBAL_LOCALES_APPLIED',
  'GLOBAL_LOCALES_INHERITED',
  'GLOBAL_GENERATION_EXCLUSIONS_INHERITED',
  'INTEGRITY_CONFIGURATION_UPDATED',
]);
const contextModes = new Set(['USAGES', 'ASSET', 'ID_PREFIX', 'NONE']);
const inheritedNote =
  'Restored inheritance uses the current defaults, not the historical effective values.';
const readdedNote =
  'Re-added locales use their default parent and full-translation requirement; previous locale-specific settings are not restored.';

const has = (snapshot: Record<string, unknown>, key: string) =>
  Object.prototype.hasOwnProperty.call(snapshot, key);
const isSnapshot = (value: unknown): value is Record<string, unknown> =>
  typeof value === 'object' && value !== null && !Array.isArray(value);
const isList = (value: unknown): value is string[] =>
  Array.isArray(value) &&
  value.every((tag: unknown) => typeof tag === 'string' && tag.length > 0 && tag.trim() === tag);
const isOverride = (value: unknown): value is string[] | null => value === null || isList(value);
const same = (before: unknown, after: unknown) => {
  if (!isList(before) || !isList(after)) return before === after;
  const previous = new Set(before);
  const next = new Set(after);
  return previous.size === next.size && [...previous].every((tag) => next.has(tag));
};

/** Build a draft change from the fields this event actually changed, never a database rollback. */
export function getHistoryRestore(
  item: ConfigurationHistoryItem,
  repositoryId?: number,
): { values: ConfigurationRestore; note?: string; unavailableReason?: string } {
  const unavailable = (unavailableReason: string) => ({ values: {}, unavailableReason });
  if (!isSnapshot(item)) {
    return unavailable('This entry does not contain valid settings snapshots.');
  }
  const { before, after } = item;
  if (!isSnapshot(before) || !isSnapshot(after)) {
    return unavailable('This entry does not contain valid settings snapshots.');
  }

  if (repositoryId === undefined) {
    if (item.action === 'GLOBAL_LOCALES_APPLIED') {
      return unavailable('Restore this bulk change from each affected repository’s history.');
    }
    if (item.action !== 'GLOBAL_LOCALES_UPDATED') {
      return unavailable('This history action does not support restoration here.');
    }
    if (
      !has(before, 'targetLocaleTags') ||
      !has(after, 'targetLocaleTags') ||
      !isList(before.targetLocaleTags) ||
      !isList(after.targetLocaleTags)
    ) {
      return unavailable('This entry does not contain complete, valid global locale lists.');
    }
    if (same(before.targetLocaleTags, after.targetLocaleTags)) {
      return unavailable('This entry did not change an editable setting.');
    }
    return {
      values: { targetLocaleTags: [...before.targetLocaleTags] },
      note: readdedNote,
    };
  }

  if (
    !Number.isSafeInteger(repositoryId) ||
    repositoryId <= 0 ||
    !repositoryActions.has(item.action)
  ) {
    return unavailable('This history action does not support repository restoration.');
  }
  const values: ConfigurationRestore = {};
  const notes = new Set<string>();
  for (const [field, effectiveField, label] of [
    ['targetLocaleTags', 'effectiveTargetLocaleTags', 'Translation locales'],
    [
      'generationExcludedLocaleTags',
      'effectiveGenerationExcludedLocaleTags',
      'Generation exclusions',
    ],
  ] as const) {
    const recorded = has(before, field);
    const effectiveRecorded = has(before, effectiveField);
    if (
      recorded !== has(after, field) ||
      effectiveRecorded !== has(after, effectiveField) ||
      (effectiveRecorded && !recorded)
    ) {
      return unavailable('This entry has incomplete settings snapshots.');
    }
    if (!recorded) continue;
    const previous = before[field];
    const next = after[field];
    if (
      !isOverride(previous) ||
      !isOverride(next) ||
      (effectiveRecorded && (!isList(before[effectiveField]) || !isList(after[effectiveField])))
    ) {
      return unavailable('This entry contains an invalid locale list.');
    }
    if (
      effectiveRecorded &&
      ((previous !== null && !same(previous, before[effectiveField])) ||
        (next !== null && !same(next, after[effectiveField])))
    ) {
      return unavailable('This entry contains inconsistent override and effective locale lists.');
    }
    if (!same(previous, next)) {
      values[field] = previous === null ? null : [...previous];
      if (previous === null) notes.add(inheritedNote);
    } else if (
      previous === null &&
      effectiveRecorded &&
      !same(before[effectiveField], after[effectiveField])
    ) {
      values[field] = [...(before[effectiveField] as string[])];
      notes.add(`${label} will use an explicit list and stop following the global list.`);
    }
    if (field === 'targetLocaleTags' && has(values, field)) {
      notes.add(readdedNote);
    }
  }

  if (has(before, 'contextMode') !== has(after, 'contextMode')) {
    return unavailable('This entry has incomplete settings snapshots.');
  }
  if (has(before, 'contextMode')) {
    const previous = before.contextMode;
    const next = after.contextMode;
    const validMode = (value: unknown): value is string | null =>
      value === null || (typeof value === 'string' && contextModes.has(value));
    if (!validMode(previous) || !validMode(next)) {
      return unavailable('This entry contains an invalid translation context mode.');
    }
    if (previous !== next) {
      values.contextMode = previous;
      if (previous === null) notes.add(inheritedNote);
    }
  }
  const integrityField = 'integrityCheckerConfigurationId';
  if (has(before, integrityField) !== has(after, integrityField)) {
    return unavailable('This entry has incomplete integrity configuration snapshots.');
  }
  if (has(before, integrityField)) {
    const previous = before[integrityField];
    const next = after[integrityField];
    const validId = (value: unknown): value is number | null =>
      value === null || (typeof value === 'number' && Number.isSafeInteger(value) && value > 0);
    if (!validId(previous) || !validId(next)) {
      return unavailable('This entry contains an invalid integrity configuration.');
    }
    if (previous !== next) {
      values.integrityCheckers = { configurationId: previous };
      notes.add(
        'Restoring an integrity configuration uses its current rules. Repository-specific checkers use the current saved repository rules.',
      );
    } else if (
      item.action === 'INTEGRITY_CONFIGURATION_UPDATED' &&
      Object.keys(values).length === 0
    ) {
      return unavailable(
        'Restore shared rule changes from the named integrity configuration’s history.',
      );
    }
  }
  if (Object.keys(values).length === 0) {
    return unavailable('This entry did not change an editable setting.');
  }
  return { values, ...(notes.size > 0 ? { note: [...notes].join(' ') } : {}) };
}

export function isIntegrityRules(value: unknown): value is IntegrityCheckerRule[] {
  return (
    Array.isArray(value) &&
    value.every(
      (rule: unknown) =>
        isSnapshot(rule) &&
        typeof rule.assetExtension === 'string' &&
        typeof rule.integrityCheckerType === 'string' &&
        rule.integrityCheckerType.length > 0,
    )
  );
}

export function sameIntegrityRules(before: IntegrityCheckerRule[], after: IntegrityCheckerRule[]) {
  const keys = (rules: IntegrityCheckerRule[]) =>
    new Set(rules.map((rule) => JSON.stringify([rule.assetExtension, rule.integrityCheckerType])));
  const left = keys(before);
  const right = keys(after);
  return left.size === right.size && [...left].every((key) => right.has(key));
}

export function getIntegrityConfigurationRestore(item: ConfigurationHistoryItem): {
  values: Partial<IntegrityCheckerConfigurationUpdate>;
  note?: string;
  unavailableReason?: string;
} {
  const unavailable = (unavailableReason: string) => ({ values: {}, unavailableReason });
  if (item.action === 'INTEGRITY_CONFIGURATION_CREATED') {
    return unavailable(
      'This entry created the configuration; there are no previous values to restore.',
    );
  }
  if (
    item.action !== 'INTEGRITY_CONFIGURATION_UPDATED' ||
    !isSnapshot(item.before) ||
    !isSnapshot(item.after)
  ) {
    return unavailable('This entry does not contain a restorable integrity configuration.');
  }
  const { before, after } = item;
  if (
    typeof before.name !== 'string' ||
    !before.name.trim() ||
    typeof after.name !== 'string' ||
    !isIntegrityRules(before.rules) ||
    !isIntegrityRules(after.rules)
  ) {
    return unavailable('This entry does not contain complete integrity configuration values.');
  }
  const values: Partial<IntegrityCheckerConfigurationUpdate> = {};
  if (before.name !== after.name) values.name = before.name;
  if (!sameIntegrityRules(before.rules, after.rules))
    values.rules = before.rules.map((rule) => ({ ...rule }));
  if (!Object.keys(values).length)
    return unavailable('This entry did not change an editable setting.');
  return {
    values,
    note: 'Saving these values updates every repository currently using this configuration.',
  };
}
