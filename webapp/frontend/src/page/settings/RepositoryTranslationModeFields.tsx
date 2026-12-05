import type {
  RepositoryModeSelection,
  RepositoryTranslationContext,
  RepositoryTranslationContextUpdate,
} from '../../api/repository-settings';
import {
  SingleSelectDropdown,
  type SingleSelectOption,
} from '../../components/SingleSelectDropdown';
import {
  REPOSITORY_TRANSLATION_MODES,
  repositoryTranslationModeLabel,
  TARGET_TRANSLATION_MODES,
  translationPromptHelp,
  translationPromptLabel,
} from '../ai-translate/translation-modes';
import {
  TRANSLATION_CONTEXT_OPTIONS,
  translationContextLabel,
} from './translation-context-options';

function usesLocalPair(mode: RepositoryModeSelection) {
  return mode === 'AUTO_WITH_HINT' || mode === 'MANUAL';
}

function lastCheck(settings: RepositoryTranslationContext) {
  if (settings.recommendationStatus === 'INCONCLUSIVE')
    return 'The last check found no clear recommendation.';
  if (settings.recommendedTranslateType && settings.recommendedRelatedStringsType) {
    return `Last recommendation: ${translationPromptLabel(settings.recommendedTranslateType)} with ${translationContextLabel(settings.recommendedRelatedStringsType)}.`;
  }
  return 'No assessment saved yet. The next translation using repository defaults will check the source strings.';
}

export function RepositoryTranslationModeFields({
  saved,
  value,
  disabled,
  onChange,
}: {
  saved?: RepositoryTranslationContext;
  value?: RepositoryTranslationContextUpdate;
  disabled: boolean;
  onChange: (value: RepositoryTranslationContextUpdate) => void;
}) {
  const options: SingleSelectOption<RepositoryModeSelection>[] = [...REPOSITORY_TRANSLATION_MODES];
  if (saved?.defaultRecommendationMode) {
    options.unshift({
      value: 'INHERIT',
      label: `Use global (${repositoryTranslationModeLabel(saved.defaultRecommendationMode)})`,
      helper: 'Follow the global repository mode, including future changes.',
    });
  }
  const mode = options.find((item) => item.value === value?.recommendationMode);
  function selectMode(next: RepositoryModeSelection | null) {
    if (!next || !value || !saved || next === value.recommendationMode) return;
    onChange({
      recommendationMode: next,
      overrideMode: usesLocalPair(next) ? null : value.overrideMode,
      configuredTranslateType: usesLocalPair(next)
        ? (value.configuredTranslateType ?? saved.effectiveTranslateType)
        : null,
      configuredRelatedStringsType: usesLocalPair(next)
        ? (value.configuredRelatedStringsType ?? saved.effectiveRelatedStringsType)
        : null,
    });
  }
  return (
    <>
      <div className="settings-field">
        <span className="settings-field__label">Mode selection</span>
        <SingleSelectDropdown
          label="Mode selection"
          options={options}
          value={mode?.value ?? null}
          onChange={selectMode}
          searchable={false}
          disabled={disabled}
        />
        {mode && <p className="settings-hint">{mode.helper}</p>}
      </div>
      {value && usesLocalPair(value.recommendationMode) && (
        <>
          <div className="settings-field">
            <span className="settings-field__label">Translation prompt</span>
            <SingleSelectDropdown
              label="Translation prompt"
              options={TARGET_TRANSLATION_MODES}
              value={value.configuredTranslateType}
              onChange={(next) => next && onChange({ ...value, configuredTranslateType: next })}
              searchable={false}
              disabled={disabled}
            />
            <p className="settings-hint">{translationPromptHelp(value.configuredTranslateType)}</p>
          </div>
          <div className="settings-field">
            <span className="settings-field__label">Related strings</span>
            <SingleSelectDropdown
              label="Related strings"
              options={TRANSLATION_CONTEXT_OPTIONS}
              value={value.configuredRelatedStringsType}
              onChange={(next) =>
                next && onChange({ ...value, configuredRelatedStringsType: next })
              }
              searchable={false}
              disabled={disabled}
            />
          </div>
        </>
      )}
      {value && !usesLocalPair(value.recommendationMode) && value.overrideMode && (
        <div className="settings-field">
          <p className="settings-hint">
            Repository context override: {translationContextLabel(value.overrideMode)}.
          </p>
          <button
            type="button"
            className="settings-button settings-button--ghost"
            disabled={disabled}
            onClick={() => onChange({ ...value, overrideMode: null })}
          >
            Clear context override
          </button>
        </div>
      )}
      {saved && (
        <>
          <p className="settings-hint">
            Current settings: {translationPromptLabel(saved.effectiveTranslateType)} with{' '}
            {translationContextLabel(saved.effectiveRelatedStringsType)}.
          </p>
          {(saved.effectiveRecommendationMode ?? saved.recommendationMode) !== 'MANUAL' && (
            <p className="settings-hint">{lastCheck(saved)}</p>
          )}
        </>
      )}
    </>
  );
}
