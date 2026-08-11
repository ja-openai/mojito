export type TextTranslationRequest = {
  source: string;
  targetLocale: string;
};

export type TextTranslationResponse = {
  translation: string;
};

export async function translateText(
  request: TextTranslationRequest,
): Promise<TextTranslationResponse> {
  const response = await fetch('/api/text-translation', {
    method: 'POST',
    credentials: 'same-origin',
    headers: {
      Accept: 'application/json',
      'Content-Type': 'application/json',
    },
    body: JSON.stringify(request),
  });

  if (!response.ok) {
    const message = await response.text().catch(() => '');
    throw new Error(message || 'Translation request failed');
  }

  return (await response.json()) as TextTranslationResponse;
}
