import { buildInlineDiffParts, type InlineDiffPart } from '../../utils/inlineDiff';

/** Highlight the known literal edit without aligning the unchanged text between occurrences. */
export function buildSourceChangeDiffParts(
  current: string,
  proposed: string,
  side: 'old' | 'new',
  find: string,
  replacement: string,
): InlineDiffPart[] {
  if (!find || current === proposed) return buildInlineDiffParts(current, proposed, side);
  const segments = current.split(find);
  // split/join keeps replacement characters such as $& literal, matching the server operation.
  if (segments.join(replacement) !== proposed) return buildInlineDiffParts(current, proposed, side);
  const parts: InlineDiffPart[] = [];
  const changed = side === 'old' ? find : replacement;
  segments.forEach((segment, index) => {
    if (segment) parts.push({ kind: 'same', value: segment });
    if (index < segments.length - 1 && changed) {
      parts.push({ kind: side === 'old' ? 'removed' : 'added', value: changed });
    }
  });
  return parts;
}
