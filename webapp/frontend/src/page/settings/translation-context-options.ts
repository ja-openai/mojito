import type { RepositoryTranslationContextMode } from '../../api/repository-settings';
import type { SingleSelectOption } from '../../components/SingleSelectDropdown';

export const TRANSLATION_CONTEXT_OPTIONS: SingleSelectOption<RepositoryTranslationContextMode>[] = [
  {
    value: 'USAGES',
    label: 'Shared usage paths within this asset',
    helper: 'Include strings that share a recorded source file with this string in the same asset.',
  },
  {
    value: 'ASSET',
    label: 'Same asset',
    helper:
      'Use other strings in this asset. In document mode, include their translations when available.',
  },
  {
    value: 'ID_PREFIX',
    label: 'Shared ID prefix within this asset',
    helper:
      'Include strings from this asset whose IDs share the part before the first dot, such as checkout.title and checkout.pay.',
  },
  {
    value: 'NONE',
    label: 'No related strings',
    helper: 'Translate the string without sending other strings as context.',
  },
];

export function translationContextLabel(mode: RepositoryTranslationContextMode) {
  return TRANSLATION_CONTEXT_OPTIONS.find((option) => option.value === mode)?.label ?? mode;
}
