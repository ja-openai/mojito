import { describe, expect, it } from 'vitest';

import { buildSourceChangeDiffParts } from './source-change-literal-diff';

describe('literal source-change diffs', () => {
  it('marks only changed apostrophes across long paragraphs', () => {
    const current = `Don't ${'change this shared sentence. '.repeat(500)} unless it's ready.`;
    const proposed = current.replace(/'/g, '’');
    const old = buildSourceChangeDiffParts(current, proposed, 'old', "'", '’');
    const next = buildSourceChangeDiffParts(current, proposed, 'new', "'", '’');
    expect(old.filter((part) => part.kind === 'removed').map((part) => part.value)).toEqual([
      "'",
      "'",
    ]);
    expect(next.filter((part) => part.kind === 'added').map((part) => part.value)).toEqual([
      '’',
      '’',
    ]);
    expect(old.map((part) => part.value).join('')).toBe(current);
    expect(next.map((part) => part.value).join('')).toBe(proposed);
  });

  it('handles adjacent and repeated deletions without marking unchanged text', () => {
    const current = "''First' and 'last''";
    const proposed = 'First and last';
    const old = buildSourceChangeDiffParts(current, proposed, 'old', "'", '');
    const next = buildSourceChangeDiffParts(current, proposed, 'new', "'", '');
    expect(old.filter((part) => part.kind === 'removed').map((part) => part.value)).toEqual(
      Array(6).fill("'"),
    );
    expect(next.every((part) => part.kind === 'same')).toBe(true);
    expect(old.map((part) => part.value).join('')).toBe(current);
    expect(next.map((part) => part.value).join('')).toBe(proposed);
  });

  it('treats find patterns and replacement dollar tokens literally', () => {
    const current = '[.*] value [.*]';
    const proposed = '$& value $&';
    expect(
      buildSourceChangeDiffParts(current, proposed, 'old', '[.*]', '$&')
        .filter((part) => part.kind === 'removed')
        .map((part) => part.value),
    ).toEqual(['[.*]', '[.*]']);
    expect(
      buildSourceChangeDiffParts(current, proposed, 'new', '[.*]', '$&')
        .filter((part) => part.kind === 'added')
        .map((part) => part.value),
    ).toEqual(['$&', '$&']);
  });

  it('falls back to the general diff if the proposal is not the configured replacement', () => {
    const parts = buildSourceChangeDiffParts('save now', 'save later', 'new', "'", '’');
    expect(parts.map((part) => part.value).join('')).toBe('save later');
    expect(
      parts
        .filter((part) => part.kind === 'added')
        .map((part) => part.value)
        .join(''),
    ).toBe('later');
  });
});
