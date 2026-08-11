import '../settings/settings-page.css';
import './text-translation-page.css';

export function TextTranslationPage() {
  return (
    <div className="settings-page text-translation-page">
      <div className="settings-page__header">
        <h1>Translate text</h1>
      </div>

      <form className="text-translation-page__form">
        <label className="settings-field" htmlFor="text-translation-source">
          <span className="settings-field__label">Source text</span>
          <textarea
            id="text-translation-source"
            className="settings-input text-translation-page__textarea"
            placeholder="Enter text to translate"
            rows={6}
          />
        </label>

        <label className="settings-field" htmlFor="text-translation-locale">
          <span className="settings-field__label">Target locale</span>
          <input
            id="text-translation-locale"
            className="settings-input text-translation-page__locale"
            defaultValue="fr"
            placeholder="fr"
          />
        </label>

        <button className="settings-button settings-button--primary" type="submit">
          Translate
        </button>
      </form>

      <section className="text-translation-page__result" aria-label="Translated result">
        <h2>Translation</h2>
        <output aria-live="polite" />
      </section>
    </div>
  );
}
