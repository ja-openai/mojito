import './apply-global-locales-dialog.css';

import { useEffect, useMemo, useRef, useState } from 'react';

import type { ApiRepository } from '../../api/repositories';
import { Modal } from '../../components/Modal';
import { useRepositories } from '../../hooks/useRepositories';

function previewChanges(repository: ApiRepository, savedTags: string[]) {
  const source = repository.sourceLocale?.bcp47Tag;
  const locales = repository.repositoryLocales;
  if (!source || !locales) {
    return { error: 'Locale information is unavailable for this repository.' };
  }
  const current = new Set(locales.map(({ locale }) => locale.bcp47Tag));
  current.delete(source);
  const next = new Set(savedTags);
  next.delete(source);
  const added = [...next].filter((tag) => !current.has(tag)).sort();
  const removed = [...current].filter((tag) => !next.has(tag)).sort();
  for (const { locale, parentLocale } of locales) {
    const parent = parentLocale?.locale.bcp47Tag;
    if (next.has(locale.bcp47Tag) && parent && parent !== source && !next.has(parent)) {
      return {
        added,
        removed,
        error: `Keep ${parent} in the global list or remove ${locale.bcp47Tag}, which inherits from it.`,
      };
    }
  }
  return { added, removed };
}

function LocaleChanges({ label, tags }: { label: string; tags?: string[] }) {
  if (!tags?.length) return null;
  if (tags.length > 8) {
    return (
      <details>
        <summary>
          {label} {tags.length} locales
        </summary>
        <p>{tags.join(', ')}</p>
      </details>
    );
  }
  return (
    <p>
      {label}: {tags.join(', ')}
    </p>
  );
}

type Props = {
  savedTags: string[];
  pending: boolean;
  error?: string;
  onApply: (ids: number[]) => void;
  onClose: () => void;
};

export function ApplyGlobalLocalesDialog({ savedTags, pending, error, onApply, onClose }: Props) {
  const repositories = useRepositories();
  const [selected, setSelected] = useState(() => new Set<number>());
  const search = useRef<HTMLInputElement>(null);
  const [filter, setFilter] = useState('');
  const rows = useMemo(
    () =>
      (repositories.data ?? [])
        .filter((repo) => !repo.isGlossary)
        .map((repo) => ({
          id: repo.id,
          name: repo.name,
          changes: previewChanges(repo, savedTags),
        })),
    [repositories.data, savedTags],
  );
  const query = filter.trim().toLowerCase();
  const visible = rows.filter(({ name }) => name.toLowerCase().includes(query));
  const selectedRows = rows.filter(({ id }) => selected.has(id));
  const blocked = selectedRows.find(({ changes }) => changes.error);
  const unavailable = pending || repositories.isError;

  useEffect(() => {
    search.current?.focus();
  }, [pending]);

  return (
    <Modal
      open
      size="lg"
      className="apply-global-locales-modal"
      ariaLabel="Apply global translation locales"
      onClose={onClose}
      closeOnBackdrop={!pending}
    >
      <div
        className="apply-global-locales"
        onKeyDown={(event) => {
          if (event.key === 'Escape' && !pending) {
            event.preventDefault();
            onClose();
          }
          if (event.key === 'Tab') {
            const controls = event.currentTarget.querySelectorAll<HTMLElement>(
              'input:enabled, button:enabled, summary',
            );
            const first = controls[0];
            const last = controls[controls.length - 1];
            if (event.shiftKey && document.activeElement === first) {
              event.preventDefault();
              last.focus();
            } else if (!event.shiftKey && document.activeElement === last) {
              event.preventDefault();
              first.focus();
            }
          }
        }}
      >
        <h2 className="modal__title">Apply global translation locales</h2>
        <div className="apply-global-locales__body">
          <p className="settings-page__hint">
            Selected repositories will use the saved global list and follow future changes to it.
          </p>
          <p className="settings-hint" role="group" aria-label="Saved global translation locales">
            {savedTags.length
              ? `Saved global locales: ${savedTags.join(', ')}`
              : 'The saved list is empty. Selected repositories will have no target locales.'}
          </p>
          <input
            ref={search}
            type="search"
            className="settings-input"
            aria-label="Find repositories"
            placeholder="Find repositories"
            value={filter}
            onChange={(event) => setFilter(event.target.value)}
          />
          {repositories.isLoading && (
            <p className="settings-hint" role="status">
              Loading repositories…
            </p>
          )}
          {repositories.isError ? (
            <div className="settings-actions">
              <p className="settings-hint is-error" role="alert">
                {repositories.error.message}
              </p>
              <button
                type="button"
                className="settings-button"
                disabled={repositories.isFetching}
                onClick={() => void repositories.refetch()}
              >
                Retry repositories
              </button>
            </div>
          ) : repositories.data && !visible.length ? (
            <p className="settings-hint">No matching repositories.</p>
          ) : null}
          {rows.length > 0 && (
            <div className="settings-actions settings-actions--wrap">
              <button
                type="button"
                className="settings-button settings-button--ghost"
                aria-label="Select all matching repositories"
                disabled={unavailable || visible.every(({ id }) => selected.has(id))}
                onClick={() => setSelected(new Set([...selected, ...visible.map(({ id }) => id)]))}
              >
                Select all matching
              </button>
              <button
                type="button"
                className="settings-button settings-button--ghost"
                disabled={unavailable || !selectedRows.length}
                onClick={() => setSelected(new Set())}
              >
                Clear selection
              </button>
            </div>
          )}
          {visible.length > 0 && (
            <ul className="apply-global-locales__list" aria-label="Repositories">
              {visible.map(({ id, name, changes }) => (
                <li key={id}>
                  <label className="settings-toggle">
                    <input
                      type="checkbox"
                      checked={selected.has(id)}
                      disabled={unavailable}
                      onChange={(event) => {
                        const next = new Set(selected);
                        if (event.target.checked) next.add(id);
                        else next.delete(id);
                        setSelected(next);
                      }}
                    />
                    {name}
                  </label>
                  <div
                    className="apply-global-locales__changes"
                    role="group"
                    aria-label={`Changes for ${name}`}
                  >
                    <LocaleChanges label="Add" tags={changes.added} />
                    <LocaleChanges label="Remove" tags={changes.removed} />
                    {!changes.error && !changes.added?.length && !changes.removed?.length && (
                      <p>No locale changes.</p>
                    )}
                    {changes.error && <p className="settings-hint is-error">{changes.error}</p>}
                  </div>
                </li>
              ))}
            </ul>
          )}
          {blocked && !visible.includes(blocked) && (
            <p className="settings-hint is-error" role="alert">
              {blocked.name}: {blocked.changes.error}
            </p>
          )}
          {error && (
            <p className="settings-hint is-error" role="alert">
              {error}
            </p>
          )}
        </div>
        <div className="apply-global-locales__footer">
          <span className="settings-hint" role="status">
            {selectedRows.length} selected
          </span>
          <div className="modal__actions">
            <button type="button" className="modal__button" disabled={pending} onClick={onClose}>
              Cancel
            </button>
            <button
              type="button"
              className="modal__button modal__button--primary"
              aria-label={pending ? 'Applying…' : 'Apply to selected repositories'}
              disabled={unavailable || !!blocked || !selectedRows.length}
              onClick={() => onApply(selectedRows.map(({ id }) => id))}
            >
              {pending ? 'Applying…' : 'Apply'}
            </button>
          </div>
        </div>
      </div>
    </Modal>
  );
}
