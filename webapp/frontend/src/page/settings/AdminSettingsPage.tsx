import './settings-page.css';

import { Navigate, useNavigate } from 'react-router-dom';

import { useUser } from '../../hooks/useUser';

export function AdminSettingsPage() {
  const user = useUser();
  const isAdmin = user.role === 'ROLE_ADMIN';
  const isPm = user.role === 'ROLE_PM';
  const navigate = useNavigate();

  if (!isAdmin && !isPm) {
    return <Navigate to="/settings/me" replace />;
  }

  return (
    <div className="settings-page">
      {isAdmin ? (
        <>
          <section className="settings-card" aria-labelledby="settings-ai-translation">
            <div className="settings-card__header">
              <h2 id="settings-ai-translation">AI Translation</h2>
            </div>
            <div className="settings-directory">
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/ai-translate');
                }}
              >
                <div className="settings-directory__title">Automation</div>
                <div className="settings-directory__description">
                  Configure AI translation automation rules.
                </div>
              </button>
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/ai-translate/prompts');
                }}
              >
                <div className="settings-directory__title">Prompts</div>
                <div className="settings-directory__description">
                  Manage locale-specific prompts and regex-triggered source rules.
                </div>
              </button>
            </div>
          </section>

          <section className="settings-card" aria-labelledby="settings-config-localization">
            <div className="settings-card__header">
              <h2 id="settings-config-localization">Config localization</h2>
            </div>
            <div className="settings-directory">
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/json-config-localization');
                }}
              >
                <div className="settings-directory__title">Localize JSON config</div>
                <div className="settings-directory__description">
                  Import JSON config, extract source strings, run MT and review, and export
                  localized JSON.
                </div>
              </button>
            </div>
          </section>

          <section className="settings-card" aria-labelledby="settings-review-automation">
            <div className="settings-card__header">
              <h2 id="settings-review-automation">Review Automation</h2>
            </div>
            <div className="settings-directory">
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/review-features');
                }}
              >
                <div className="settings-directory__title">Review features</div>
                <div className="settings-directory__description">
                  Group repositories into review scopes.
                </div>
              </button>
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/review-automations');
                }}
              >
                <div className="settings-directory__title">Review automations</div>
                <div className="settings-directory__description">
                  Manage schedules and automated review runs.
                </div>
              </button>
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/review-automation-runs');
                }}
              >
                <div className="settings-directory__title">Automation runs</div>
                <div className="settings-directory__description">
                  Review recent manual and scheduled automation runs.
                </div>
              </button>
            </div>
          </section>

          <section className="settings-card" aria-labelledby="settings-review-reporting">
            <div className="settings-card__header">
              <h2 id="settings-review-reporting">Review reporting</h2>
            </div>
            <div className="settings-directory">
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/linguist-time-spent');
                }}
              >
                <div className="settings-directory__title">Linguist time spent</div>
                <div className="settings-directory__description">
                  Review self-reported time and decision cadence by linguist, language, and project.
                </div>
              </button>
            </div>
          </section>

          <section className="settings-card" aria-labelledby="settings-glossaries">
            <div className="settings-card__header">
              <h2 id="settings-glossaries">Glossaries</h2>
            </div>
            <div className="settings-directory">
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/glossary-term-index/workflow');
                }}
              >
                <div className="settings-directory__title">Glossary workflow</div>
                <div className="settings-directory__description">
                  See which glossary build steps are automated and where humans decide.
                </div>
              </button>
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/glossary-term-index');
                }}
              >
                <div className="settings-directory__title">Glossary automation</div>
                <div className="settings-directory__description">
                  Extract terms, run AI review, generate candidates, and monitor automation jobs.
                </div>
              </button>
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/glossary-term-index/terms');
                }}
              >
                <div className="settings-directory__title">Extracted terms</div>
                <div className="settings-directory__description">
                  Search indexed raw terms and inspect source text unit examples.
                </div>
              </button>
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/glossary-term-index/candidates');
                }}
              >
                <div className="settings-directory__title">Candidates</div>
                <div className="settings-directory__description">
                  Inspect generated glossary candidate suggestions and create review projects.
                </div>
              </button>
            </div>
          </section>

          <section className="settings-card" aria-labelledby="settings-user-management">
            <div className="settings-card__header">
              <h2 id="settings-user-management">User management</h2>
            </div>
            <div className="settings-directory">
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/users');
                }}
              >
                <div className="settings-directory__title">Users</div>
                <div className="settings-directory__description">
                  Manage Mojito users and roles.
                </div>
              </button>
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/teams');
                }}
              >
                <div className="settings-directory__title">Teams</div>
                <div className="settings-directory__description">
                  Manage teams, pools, and ownership.
                </div>
              </button>
            </div>
          </section>

          <section className="settings-card" aria-labelledby="settings-temporary-tools">
            <div className="settings-card__header">
              <h2 id="settings-temporary-tools">Temporary tools</h2>
            </div>
            <div className="settings-directory">
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/temporary-bulk-translation-accept');
                }}
              >
                <div className="settings-directory__title">Bulk translation accept</div>
                <div className="settings-directory__description">
                  One-off admin tool to accept imported or older review-needed translations.
                </div>
              </button>
            </div>
          </section>

          <section className="settings-card" aria-labelledby="settings-operations">
            <div className="settings-card__header">
              <h2 id="settings-operations">Operations</h2>
            </div>
            <div className="settings-directory">
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/repositories');
                }}
              >
                <div className="settings-directory__title">Repository settings</div>
                <div className="settings-directory__description">
                  Configure translation locales, AI context, file generation, and integrity checkers
                  for a repository.
                </div>
              </button>
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/translation-locales');
                }}
              >
                <div className="settings-directory__title">Global translation locales</div>
                <div className="settings-directory__description">
                  Set the default target locales for repositories without an override.
                </div>
              </button>
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/integrity-checkers');
                }}
              >
                <div className="settings-directory__title">Integrity checker configurations</div>
                <div className="settings-directory__description">
                  Create named checker configurations to share across repositories.
                </div>
              </button>
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/generation');
                }}
              >
                <div className="settings-directory__title">Localized file generation</div>
                <div className="settings-directory__description">
                  Set default file generation exclusions for repositories without an override.
                </div>
              </button>
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/blob-cleanup');
                }}
              >
                <div className="settings-directory__title">Database blob cleanup</div>
                <div className="settings-directory__description">
                  Configure, run, and monitor prefix-based database blob cleanup.
                </div>
              </button>
            </div>
          </section>
        </>
      ) : null}

      {isPm ? (
        <>
          <section className="settings-card" aria-labelledby="settings-team-directory">
            <div className="settings-card__header">
              <h2 id="settings-team-directory">Team settings</h2>
            </div>
            <div className="settings-directory">
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/teams');
                }}
              >
                <div className="settings-directory__title">Teams</div>
                <div className="settings-directory__description">
                  Review teams and pools you manage.
                </div>
              </button>
            </div>
          </section>

          <section className="settings-card" aria-labelledby="settings-pm-json-config-localization">
            <div className="settings-card__header">
              <h2 id="settings-pm-json-config-localization">JSON config localization</h2>
            </div>
            <div className="settings-directory">
              <button
                type="button"
                className="settings-directory__card"
                onClick={() => {
                  void navigate('/settings/system/json-config-localization');
                }}
              >
                <div className="settings-directory__title">Localize JSON config</div>
                <div className="settings-directory__description">
                  Import JSON config, extract source strings, run MT and review, and export
                  localized JSON.
                </div>
              </button>
            </div>
          </section>
        </>
      ) : null}
    </div>
  );
}
