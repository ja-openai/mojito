import type { ReactNode } from 'react';

type Props = {
  children?: ReactNode;
  dirty: boolean;
  pending: boolean;
  saved: boolean;
  error?: string;
  saveDisabled?: boolean;
  discardDisabled?: boolean;
  idleMessage?: string;
  scope?: string;
  onSave: () => void;
  onDiscard: () => void;
};

export function SettingsActionsFooter({
  children,
  dirty,
  pending,
  saved,
  error,
  saveDisabled = false,
  discardDisabled = false,
  idleMessage = 'No unsaved changes',
  scope,
  onSave,
  onDiscard,
}: Props) {
  return (
    <footer
      className="settings-actions-footer"
      aria-label={scope ? `Actions for ${scope}` : 'Settings actions'}
    >
      <div className="settings-actions-footer__content">
        <p
          className={`settings-actions-footer__status${error ? ' is-error' : ''}`}
          role={error ? 'alert' : 'status'}
        >
          {pending
            ? 'Saving changes…'
            : error || (dirty ? 'Unsaved changes' : saved ? 'Changes saved' : idleMessage)}
        </p>
        <div className="settings-actions">
          {children}
          <button
            type="button"
            className="settings-button settings-button--ghost"
            aria-label={scope ? `Discard changes to ${scope}` : undefined}
            onClick={onDiscard}
            disabled={pending || !dirty || discardDisabled}
          >
            {scope ? 'Discard' : 'Discard changes'}
          </button>
          <button
            type="button"
            className="settings-button settings-button--primary"
            aria-label={scope ? `Save ${scope}` : undefined}
            onClick={onSave}
            disabled={pending || !dirty || saveDisabled}
          >
            {scope ? 'Save' : 'Save changes'}
          </button>
        </div>
      </div>
    </footer>
  );
}
