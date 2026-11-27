import { describe, expect, it } from 'vitest';

import {
  buildIsolateWarnings,
  buildTextAssistWarnings,
  getVisibleTextMarker,
} from './textCharacters';

describe('textCharacters', () => {
  it('detects whitespace and invisible character issues', () => {
    expect(buildTextAssistWarnings('Save', ' Save\u200f\u00a0')).toEqual([
      { code: 'leading-space', message: 'Unexpected leading whitespace at start.' },
      { code: 'trailing-space', message: 'Unexpected trailing whitespace at end.' },
      { code: 'nbsp', message: 'Contains non-breaking spaces.' },
      {
        code: 'invisible',
        message: 'Contains invisible directional or zero-width characters.',
      },
    ]);
  });

  it('reports unbalanced isolates', () => {
    expect(buildIsolateWarnings('\u2066Nova')).toEqual([
      {
        title: 'Unclosed LRI',
        message: 'LRI at character 1 needs a later PDI.',
        index: 0,
      },
    ]);
  });

  it('returns bidi marker metadata for invisible editor decorations', () => {
    expect(getVisibleTextMarker('\u2066')).toEqual({
      label: 'LRI (left-to-right isolate)',
      text: '<LRI>',
    });
    expect(getVisibleTextMarker('\u2069')).toEqual({
      label: 'PDI (pop directional isolate)',
      text: '<PDI>',
    });
  });

  it('returns marker metadata for invisible editor decorations', () => {
    expect(getVisibleTextMarker(' ')).toEqual({ label: 'space', text: '·' });
    expect(getVisibleTextMarker('\n')).toEqual({ label: 'line feed', text: '↵\n' });
    expect(getVisibleTextMarker('x')).toBeNull();
  });
});
