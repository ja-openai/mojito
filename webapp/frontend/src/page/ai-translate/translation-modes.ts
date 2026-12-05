import type { RepositoryRecommendationMode } from '../../api/repository-settings';
import type { SingleSelectOption } from '../../components/SingleSelectDropdown';

export const REPOSITORY_TRANSLATION_MODES: SingleSelectOption<RepositoryRecommendationMode>[] = [
  {
    value: 'AUTO',
    label: 'Auto',
    helper:
      'Use the last confident recommendation. Until there is one, use the fallback prompt and related strings.',
  },
  {
    value: 'AUTO_WITH_HINT',
    label: 'Auto with a hint',
    helper:
      'Use the latest recommendation when it is confident. Otherwise, use the selected prompt and related strings as a hint.',
  },
  {
    value: 'MANUAL',
    label: 'Manual',
    helper: 'Use the selected prompt and related strings. Skip automatic checks.',
  },
];

export function repositoryTranslationModeLabel(mode: RepositoryRecommendationMode): string {
  return REPOSITORY_TRANSLATION_MODES.find((option) => option.value === mode)?.label ?? mode;
}

export const TARGET_TRANSLATION_MODES = [
  {
    value: 'TARGET_ONLY_NEW',
    label: 'Text units (v1)',
    helper:
      'Translate individual strings, such as button labels or error messages, using their descriptions and any related source strings.',
  },
  {
    value: 'TARGET_ONLY_DOCUMENT_V1',
    label: 'Document context (v1)',
    helper:
      'Translate passages that read together. With Same asset, online runs can use surrounding text and existing translations to keep wording consistent.',
  },
];

export function translationPromptLabel(type: string) {
  return TARGET_TRANSLATION_MODES.find((option) => option.value === type)?.label ?? type;
}

export function translationPromptHelp(type: string | null) {
  return TARGET_TRANSLATION_MODES.find((option) => option.value === type)?.helper;
}
