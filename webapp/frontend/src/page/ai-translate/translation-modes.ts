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
