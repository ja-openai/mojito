export const TARGET_TRANSLATION_MODES = [
  { value: 'TARGET_ONLY_NEW', label: 'Text units (v1)' },
  { value: 'TARGET_ONLY_DOCUMENT_V1', label: 'Document context (v1)' },
];

export function translationPromptLabel(type: string) {
  return TARGET_TRANSLATION_MODES.find((option) => option.value === type)?.label ?? type;
}
