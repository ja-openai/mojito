import type {
  RepositoryRecommendationMode,
  RepositoryTranslationContext,
  RepositoryTranslationContextUpdate,
} from '../../api/repository-settings';
import {
  SingleSelectDropdown,
  type SingleSelectOption,
} from '../../components/SingleSelectDropdown';
import {
  TARGET_TRANSLATION_MODES,
  translationPromptHelp,
  translationPromptLabel,
} from '../ai-translate/translation-modes';
import {
  TRANSLATION_CONTEXT_OPTIONS,
  translationContextLabel,
} from './translation-context-options';

const MODES: SingleSelectOption<RepositoryRecommendationMode>[] = [
  {
    value: 'AUTO',
    label: 'Auto',
    helper:
      'Use the last confident recommendation. Until there is one, use the global translation settings.',
  },
  {
    value: 'AUTO_WITH_HINT',
    label: 'Auto with a hint',
    helper:
      'Use your chosen prompt and related strings unless the latest check finds a clear recommendation.',
  },
  {
    value: 'MANUAL',
    label: 'Manual',
    helper:
      'Always use your chosen prompt and related strings. The daily check skips this repository.',
  },
];

function lastCheck(settings: RepositoryTranslationContext) {
  if (settings.recommendationStatus === 'INCONCLUSIVE')
    return 'The last check found no clear recommendation.';
  if (settings.recommendedTranslateType && settings.recommendedRelatedStringsType) {
    return `Last recommendation: ${translationPromptLabel(settings.recommendedTranslateType)} with ${translationContextLabel(settings.recommendedRelatedStringsType)}.`;
  }
  return 'No check yet. The first translation using repository defaults will check the source strings.';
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
  const mode = MODES.find((item) => item.value === value?.recommendationMode);
  function selectMode(next: RepositoryRecommendationMode | null) {
    if (!next || !value || !saved || next === value.recommendationMode) return;
    onChange({
      recommendationMode: next,
      overrideMode: null,
      configuredTranslateType:
        next === 'AUTO' ? null : (value.configuredTranslateType ?? saved.effectiveTranslateType),
      configuredRelatedStringsType:
        next === 'AUTO'
          ? null
          : (value.configuredRelatedStringsType ?? saved.effectiveRelatedStringsType),
    });
  }
  return (
    <>
      <div className="settings-field">
        <span className="settings-field__label">Mode selection</span>
        <SingleSelectDropdown
          label="Mode selection"
          options={MODES}
          value={mode?.value ?? null}
          onChange={selectMode}
          searchable={false}
          disabled={disabled}
        />
        {mode && <p className="settings-hint">{mode.helper}</p>}
      </div>
      {value && value.recommendationMode !== 'AUTO' && (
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
      {value?.recommendationMode === 'AUTO' && value.overrideMode && (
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
          {value?.recommendationMode !== 'MANUAL' && (
            <p className="settings-hint">{lastCheck(saved)}</p>
          )}
        </>
      )}
    </>
  );
}
