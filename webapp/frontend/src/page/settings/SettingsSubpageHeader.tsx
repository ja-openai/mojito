import type { MouseEvent, ReactNode } from 'react';
import { Link } from 'react-router-dom';

type SettingsSubpageHeaderProps = {
  backTo: string;
  backLabel: string;
  onBack?: () => void;
  breadcrumbs?: readonly { label: string; to: string }[];
  beforeNavigate?: () => boolean;
  context?: ReactNode;
  title: ReactNode;
  titleSuffix?: ReactNode;
  centerContent?: ReactNode;
  rightContent?: ReactNode;
};

export function SettingsSubpageHeader({
  backTo,
  backLabel,
  onBack,
  breadcrumbs,
  beforeNavigate,
  context,
  title,
  titleSuffix,
  centerContent,
  rightContent,
}: SettingsSubpageHeaderProps) {
  const TitleGroup = breadcrumbs ? 'nav' : 'div';
  function handleLinkClick(event: MouseEvent<HTMLAnchorElement>) {
    if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey)
      return;
    if (beforeNavigate && !beforeNavigate()) event.preventDefault();
  }

  return (
    <header className="settings-subpage__topbar">
      <div className="settings-subpage__topbar-row">
        <div className="settings-subpage__topbar-group settings-subpage__topbar-group--left">
          {onBack ? (
            <button
              type="button"
              className="settings-subpage__topbar-back"
              aria-label={backLabel}
              title={backLabel}
              onClick={onBack}
            >
              <svg
                className="settings-subpage__topbar-back-icon"
                viewBox="0 0 24 24"
                aria-hidden="true"
                focusable="false"
              >
                <path
                  d="M20 12H6m0 0l5-5m-5 5l5 5"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="1.8"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                />
              </svg>
            </button>
          ) : (
            <Link
              to={backTo}
              onClick={handleLinkClick}
              className="settings-subpage__topbar-back"
              aria-label={backLabel}
              title={backLabel}
            >
              <svg
                className="settings-subpage__topbar-back-icon"
                viewBox="0 0 24 24"
                aria-hidden="true"
                focusable="false"
              >
                <path
                  d="M20 12H6m0 0l5-5m-5 5l5 5"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="1.8"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                />
              </svg>
            </Link>
          )}
          <TitleGroup
            className="settings-subpage__topbar-copy"
            aria-label={breadcrumbs ? 'Breadcrumb' : undefined}
          >
            {breadcrumbs?.map(({ label, to }) => (
              <span className="settings-subpage__breadcrumb" key={to}>
                <Link to={to} onClick={handleLinkClick}>
                  {label}
                </Link>
                <span aria-hidden="true">›</span>
              </span>
            ))}
            {context ? <div className="settings-subpage__topbar-context">{context}</div> : null}
            <h1
              className="settings-subpage__topbar-title"
              aria-current={breadcrumbs ? 'page' : undefined}
            >
              {title}
            </h1>
            {titleSuffix}
          </TitleGroup>
        </div>
        {centerContent ? (
          <div className="settings-subpage__topbar-group settings-subpage__topbar-group--center">
            {centerContent}
          </div>
        ) : null}
        {rightContent ? (
          <div className="settings-subpage__topbar-group settings-subpage__topbar-group--right">
            {rightContent}
          </div>
        ) : null}
      </div>
    </header>
  );
}
