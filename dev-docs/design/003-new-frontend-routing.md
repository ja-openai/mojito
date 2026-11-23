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
  and File generation / pull. Each section has its own save, reset, loading, and error state.
  Saving one section preserves the others' drafts. Switching repositories confirms discarding
  unsaved changes from any section and is disabled while any section is saving.
- Target locale reads and writes use `/api/repositories/{id}/target-locales`, avoiding the legacy
  whole-repository update. The source locale, retained targets' inheritance and partial-translation
  flags, integrity checkers, and generation exclusions are preserved. New targets inherit from
  the source and require full translation. Removing a parent needed by a retained child is rejected.
- Translation context uses the narrow `/api/repositories/{id}/translation-context` endpoint. It
  displays the saved override, server fallback, and effective related-string mode. Use server
  default removes the override; `NONE` explicitly disables related strings. These defaults apply
  to AI Translate callers beyond scheduled automation. See [AI translation quality](032-ai-translation-quality.md#repository-context-defaults).
- File generation / pull displays global exclusions, editable additional repository exclusions,
  and their effective union. Global exclusions remain editable on the separate system-wide page.
  Repository saves use the existing `/api/repositories/{id}/generation-excluded-locales` endpoint;
  they cannot re-enable globally excluded locales. Rules outside current target membership and
  overlapping global/repository rules remain saved. Unsaved effective exclusions are labeled as
  a preview. Translation membership and AI automation locale exclusions remain separate controls.
