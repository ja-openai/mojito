import '../settings/settings-page.css';
import './text-translation-page.css';

import { useState } from 'react';

import { translateText } from '../../api/text-translation';

export function TextTranslationPage() {
  const [source, setSource] = useState('');
  const [targetLocale, setTargetLocale] = useState('fr');
  const [translation, setTranslation] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function submitTranslation() {
    setLoading(true);
    setError(null);
    setTranslation('');

    try {
      const response = await translateText({ source, targetLocale });
      setTranslation(response.translation);
    } catch (translationError) {
      setError(
        translationError instanceof Error ? translationError.message : 'Translation request failed',
      );
    } finally {
      setLoading(false);
    }
  }

  return (
    <div className="settings-page text-translation-page">
      <div className="settings-page__header">
        <h1>Translate text</h1>
      </div>

      <form
        className="text-translation-page__form"
        onSubmit={(event) => {
          event.preventDefault();
          void submitTranslation();
        }}
      >
        <label className="settings-field" htmlFor="text-translation-source">
          <span className="settings-field__label">Source text</span>
          <textarea
            id="text-translation-source"
            className="settings-input text-translation-page__textarea"
            placeholder="Enter text to translate"
            rows={6}
            value={source}
            onChange={(event) => setSource(event.target.value)}
          />
        </label>

        <label className="settings-field" htmlFor="text-translation-locale">
          <span className="settings-field__label">Target locale</span>
          <input
            id="text-translation-locale"
            className="settings-input text-translation-page__locale"
            placeholder="fr"
            value={targetLocale}
            onChange={(event) => setTargetLocale(event.target.value)}
          />
        </label>

        <button
          className="settings-button settings-button--primary"
          type="submit"
          disabled={loading || !source.trim() || !targetLocale.trim()}
        >
          {loading ? 'Translating…' : 'Translate'}
        </button>
      </form>

      {error ? (
        <p className="settings-hint is-error" role="alert">
          {error}
        </p>
      ) : null}

      <section className="text-translation-page__result" aria-label="Translated result">
        <h2>Translation</h2>
        <output aria-live="polite">{translation}</output>
      </section>
    </div>
  );
}
