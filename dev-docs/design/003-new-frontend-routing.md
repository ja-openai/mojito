Frontend Routing + Shell Layout
===================================

Context
- The frontend has grown into the main SPA for most Mojito routes.
- The SPA is served from root paths. Old `/n` links are redirected server-side to their root-path equivalents.

Goals
- Use React Router with `BrowserRouter` and root-path routes to align with server forwarding and deep links.
- Introduce a shared shell layout with top navigation and routed content slots.
- Provide initial routes for Repositories and Workbench with sensible defaults/redirects.
- Establish baseline theming tokens and page structure CSS for light/dark support.

Non-goals
- No data fetching, auth, or real page content yet—routes are placeholders.
- No design system or component library decisions; styles are minimal tokens/layout only.
- No 404/500 UX polish beyond redirecting unknown paths.

Plan (narrow)
- Add `react-router-dom@^7` dependency.
- Wrap `App` in `BrowserRouter`, define `Routes`/`Route` tree with a shared `AppLayout` using `Outlet`.
- Provide nav links for `/repositories` and `/workbench`; redirect `/` and fallthrough paths to `/repositories`.
- Add `app.css` with CSS variables (colors, spacing, radius) and shell layout styles, and import it in `App.tsx`.

Stateful dashboard navigation
- Workbench and Review Projects keep their current filters in per-tab `sessionStorage`, addressed by
  the `ws` and `rps` query tokens respectively.
- The shared header retains the latest observed token for each dashboard while navigating among
  header routes, and Review Project subroutes propagate `rps` through their back links.
- Workbench Details is a normal link: regular clicks open in the current tab; modified clicks and
  middle-click retain the browser's native behavior. Leaving an unsaved translation uses the existing
  discard confirmation.
- Before opening Details in the current tab, Workbench records the applied search, result limit,
  sort order, row identity, and the row's viewport offset on its history entry. Both browser Back and
  Details' Back action restore that entry. Restoration waits for the originating virtual row to render, then
  restores its viewport position, focuses its Details link, and briefly highlights the row. This uses
  the row's measured position so variable row heights do not shift the return target. If it no longer
  matches the refreshed results, the saved scroll position is used instead. History restoration does
  not change account defaults.
- Details links include the applied search and sort order in a URL fragment. Opening one in another
  tab offers “Open in Workbench”: it runs the original search in that tab and highlights the text unit.
  It does not depend on the original tab or its session storage. Same-tab navigation continues to use
  its history entry for Back. Links without search context retain the basic Workbench destination.
  Filter-session tokens themselves are not shareable links.

Open questions
- Should navigation highlight active routes or adopt a design-system component?
- Do we want per-route code splitting once pages grow?
- Where should shared tokens live long-term (global CSS vs. theming system)?
- Keep legacy route aliases explicit in `NewFrontendController` and redirect them in the SPA when there is a current replacement route.

Review project management permissions
- PMs can close and reopen projects assigned to them or belonging to their PM teams, without
  needing translation-locale permissions. Admins retain access to all projects.
- The project list exposes selection and batch Close/Reopen actions to PMs. The service checks
  access to every selected project before changing any status. Delete, request editing, and
  decided-count recomputation remain admin-only in the list.
- Individual and batch status changes share the same lifecycle: closing an open project closes
  its assignment window and computes time statistics; reopening a closed project starts a new
  window for its assigned translator. Repeating the current status does not repeat these actions.
- Translators keep their existing single-project locale checks and can close only completed projects.
- PMs and admins can edit an individual project's due date from its header. PMs use the same
  assignment/team access rules as status changes, without translation-locale permissions.
  This updates only that project; request-wide metadata editing remains admin-only in the UI.

Team settings navigation
- Team details keep the title and section tabs visible above a scrolling content pane.
- General, Translators, and the admin-only PM and Slack sections show one panel at a time;
  switching sections preserves unsaved drafts and editor modes.
- Long rosters and Slack mappings scroll within bounded lists, with sticky column headings.
  Slack mappings also scroll horizontally on narrow screens.

Repository settings
-------------------

- `/settings/system/repositories` is the admin entry point for repository configuration. It uses
  one shared repository selector and three sections: Translation locales, Translation context,
  and File generation / pull. One persistent **Save changes** / **Discard changes** footer applies
  to all three sections, reusing the My Settings action pattern. Saving commits all repository
  settings in one transaction; a failure preserves every draft. Switching repositories confirms
  discarding unsaved changes and is disabled while saving. The global translation locale page
  uses the same footer; applying saved global locales to repositories remains a separate action.
- `/settings/system/translation-locales` manages the global translation locale list. Repository
  Translation locales chooses **Use global locales** or **Override locale list**, with a complete
  replacement list; an empty override means no target locales. Global changes update inherited
  repositories' actual locale membership, excluding each repository's source locale. Existing
  repositories migrate as explicit overrides; new ordinary repositories inherit an initially
  empty global list. Managed glossary repositories keep explicit locale membership.
- The global page also applies the saved list to selected repositories. The **Repositories**
  dropdown provides **Select all** for the visible results and **Clear** for the entire selection.
  Clear the search filter to select every eligible repository. Applying replaces their overrides
  and enables inheritance for future global changes. Save or discard an unsaved global draft first.
  The request sends explicit selected IDs to `POST /api/translation-locales/apply`; hidden,
  deleted, and glossary backing repositories are ineligible. The operation validates the entire
  selection before changing any repository.
- Target locale reads use `/api/repositories/{id}/target-locales`; override writes use its
  `/override` endpoint with `overrideLocaleTags` (null inherits, an array replaces). The legacy
  array PUT remains an explicit replacement. The source locale, retained targets' inheritance
  and partial-translation flags, integrity checkers, and generation exclusions are preserved.
  New targets inherit from the source and require full translation. Removing a parent needed
  by a retained child is rejected; global saves validate every inherited repository atomically.
- The combined repository endpoint, `/api/repositories/{id}/settings`, reads all repository sections
  and accepts a full replacement of their overrides: `targetLocaleTags`, `contextMode`, and
  `generationExcludedLocaleTags` are required; null inherits the corresponding default. Existing
  individual endpoints remain supported. Combined settings and configuration history are admin-only.
  Optional `integrityCheckers: {configurationId}` selects a named configuration; a null ID restores
  the saved repository-specific checker map. Omitting this object preserves the selection for older clients.
- Translation context uses the narrow `/api/repositories/{id}/translation-context` endpoint. It
  displays the saved override, server fallback, and effective related-string mode. Use server
  default removes the override; `NONE` explicitly disables related strings. These defaults apply
  to AI Translate callers beyond scheduled automation. See [AI translation quality](032-ai-translation-quality.md#repository-context-defaults).
- File generation / pull uses the same inherit-or-replace choice for exclusions. A complete
  repository override can re-enable globally excluded locales; an empty override excludes none.
  Global exclusions remain editable on the separate system-wide page. Repository settings reads
  use `/api/repositories/{id}/generation-excluded-locales/settings`; `/override` writes accept
  `overrideLocaleTags` (null inherits, an array replaces). Rules can include any catalog locale,
  including the source, because generation can explicitly export a source locale. Migration
  preserves existing effective exclusions by freezing nonempty old additional lists with their
  global exclusions; repositories without additions inherit. Rules outside current target
  membership remain saved. Unsaved effective exclusions are labeled as a preview. Translation
  membership and AI automation locale exclusions remain separate controls.
- **Integrity checker configurations** at `/settings/system/integrity-checkers` manages reusable named
  configurations, each containing exact asset-extension/checker pairs. The list shows each name,
  covered extensions, rule count, and repository count. **New configuration** opens `/new`;
  configuration names link to `/{configurationId}` for direct editing. Creating a configuration
  replaces the new-page URL with its saved ID. The editor places history in the header, shows
  repository usage above the form, and uses a compact rules table and the shared Save/Discard
  footer. Back confirms discarding unsaved edits; other app navigation retains drafts until saved
  or discarded, and reload/close warns while any draft remains. Repository settings selects
  one configuration or uses its existing repository-specific rules. A selected configuration replaces
  the complete active rule map; unmatched extensions receive no configured checks. Changes apply to
  every linked repository on subsequent checker resolution, without rewriting or revalidating existing
  translations. The page shows affected repositories and uses the shared Save/Discard footer.
  Last-extension matching remains case-sensitive; `.mf2.json` matches `json`, and no wildcard or suffix
  matching is introduced. Existing repository rules remain saved for switching back. There is no
  automatic assignment or global default configuration, and configurations cannot be deleted here.
  V136 stores named configurations and assignments and adds their history scope. Configuration
  edits record their own name/rules history and affected repository snapshots. The history modal restores
  configuration values into a draft; restoring a repository assignment uses that configuration's current
  rules. Shared rule changes are restored from the configuration's own history. The legacy CLI checker
  payload remains repository-specific so unrelated read-modify-write operations preserve fallback rules.
- Repository settings and global translation locales open paginated **View history** in a modal with actor,
  timestamp, and before/after values. V135 introduces immutable configuration events. Each combined
  repository save records one event in the same transaction as its settings; unchanged saves and
  failed saves leave no events. Global edits record effective changes for inheriting repositories,
  and bulk adoption records the changed repositories on both the global and repository histories.
  The current scope is these settings services and their individual API endpoints, including global
  generation exclusions. Earlier changes, deployment property edits, and legacy CLI locale edits
  are not backfilled or tracked by this history. Each event displays a before/after diff.
  **Restore previous values** previews a patch against the current form; **Use these values**
  loads it into the draft, preserving fields the event did not change. The existing **Save changes**
  commits it atomically and appends a new event. Restoring inheritance follows current defaults.
  Restoring a previous effective list after an inherited global change creates an explicit repository
  override, explained in the preview. Global bulk summaries direct users to each repository's
  history because the summary does not contain prior overrides. Previously removed locale parents
  and partial-translation flags are not in these snapshots and cannot be recovered by restoring tags.
  History reads use `/api/repositories/{id}/settings/history`, `/api/translation-locales/history`,
  and `/api/generation-excluded-locales/history`; optional `beforeId` paginates backward in groups
  of 20. Null overrides remain distinct from explicit empty lists in saved history.
