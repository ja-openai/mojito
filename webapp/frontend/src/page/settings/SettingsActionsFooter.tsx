type Props = {
  dirty: boolean;
  pending: boolean;
  saved: boolean;
  error?: string;
  saveDisabled?: boolean;
  discardDisabled?: boolean;
  idleMessage?: string;
  onSave: () => void;
  onDiscard: () => void;
};

export function SettingsActionsFooter({
  dirty,
  pending,
  saved,
  error,
  saveDisabled = false,
  discardDisabled = false,
  idleMessage = 'No unsaved changes',
  onSave,
  onDiscard,
}: Props) {
  return (
    <footer className="settings-actions-footer" aria-label="Settings actions">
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
          <button
            type="button"
            className="settings-button settings-button--ghost"
            onClick={onDiscard}
            disabled={pending || !dirty || discardDisabled}
          >
            Discard changes
          </button>
          <button
            type="button"
            className="settings-button settings-button--primary"
            onClick={onSave}
            disabled={pending || !dirty || saveDisabled}
          >
            Save changes
          </button>
        </div>
      </div>
    </footer>
  );
}
