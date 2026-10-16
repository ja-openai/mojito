import { useState } from 'react';

import type { ApiRepository } from '../../api/repositories';
import { RepositorySingleSelect } from '../../components/RepositorySingleSelect';
import { SingleSelectDropdown } from '../../components/SingleSelectDropdown';
import { useRepositorySelectionOptions } from '../../utils/repositorySelection';

const CONTEXT_OPTIONS = [
  { value: 'USAGES', label: 'USAGES — Shared usage paths within this asset' },
  { value: 'ASSET', label: 'ASSET — Same asset' },
  { value: 'ID_PREFIX', label: 'ID_PREFIX — Shared ID prefix within this asset' },
  { value: 'NONE', label: 'NONE — No related strings' },
];

export function AiTranslateRepositoryContextField({
  repositories,
  relatedStringsTypeByRepositoryId,
  onChange,
  disabled = false,
}: {
  repositories: ApiRepository[];
  relatedStringsTypeByRepositoryId: Record<string, string>;
  onChange: (next: Record<string, string>) => void;
  disabled?: boolean;
}) {
  const [repositoryId, setRepositoryId] = useState<number | null>(null);
  const repositoryOptions = useRepositorySelectionOptions(
    repositories.filter((item) => !relatedStringsTypeByRepositoryId[String(item.id)]),
  );
  const getRepositoryName = (id: string) =>
    repositories.find((item) => String(item.id) === id)?.name ?? `Repository #${id}`;
  const rules = Object.entries(relatedStringsTypeByRepositoryId);
  const updateContext = (id: string, mode: string | null) => {
    const next = { ...relatedStringsTypeByRepositoryId };
    if (mode === null) {
      delete next[id];
    } else {
      next[id] = mode;
    }
    onChange(next);
  };

  return (
    <div className="settings-field">
      <div className="settings-field__label">Translation context by repository</div>
      <p className="settings-hint">
        Choose which related strings accompany AI translation, then Save. Applies to scheduled runs,
        Run now, and direct requests using the repository default. An explicit request choice takes
        precedence.
      </p>
      <p className="settings-hint">
        Repositories without an override use the server default: USAGES unless configured otherwise.
        Remove an override to restore that default. Related strings stay within the same asset.
      </p>
      {rules.length ? (
        <ul className="settings-locale-exclusions" aria-label="Repository translation context">
          {rules.map(([id, mode]) => {
            const name = getRepositoryName(id);
            const isAvailable = repositories.some((item) => String(item.id) === id);
            return (
              <li
                key={id}
                className="settings-locale-exclusions__row"
                aria-label={`Translation context for ${name}`}
              >
                <div className="settings-locale-exclusions__details">
                  <span className="settings-field__label">{name}</span>
                  <SingleSelectDropdown
                    label="Translation context"
                    options={CONTEXT_OPTIONS}
                    value={mode}
                    onChange={(next) => updateContext(id, next)}
                    searchable={false}
                    disabled={disabled || !isAvailable}
                    buttonAriaLabel={`Translation context for ${name}`}
                  />
                </div>
                <button
                  type="button"
                  className="settings-button settings-button--ghost"
                  onClick={() => updateContext(id, null)}
                  disabled={disabled}
                  aria-label={`Remove translation context for ${name}`}
                >
                  Remove
                </button>
              </li>
            );
          })}
        </ul>
      ) : (
        <p className="settings-hint">No translation context overrides configured.</p>
      )}
      <RepositorySingleSelect
        options={repositoryOptions}
        value={repositoryId}
        onChange={setRepositoryId}
        disabled={disabled || repositoryOptions.length === 0}
        placeholder="Add repository"
        className="settings-repository-select"
        buttonAriaLabel="Choose repository for translation context"
      />
      {repositoryId !== null ? (
        <SingleSelectDropdown
          label="Translation context"
          options={CONTEXT_OPTIONS}
          value={null}
          onChange={(mode) => {
            if (mode !== null) {
              updateContext(String(repositoryId), mode);
              setRepositoryId(null);
            }
          }}
          placeholder="Choose translation context"
          searchable={false}
          disabled={disabled}
          className="settings-repository-select"
          buttonAriaLabel={`Choose translation context for ${getRepositoryName(String(repositoryId))}`}
        />
      ) : null}
    </div>
  );
}
