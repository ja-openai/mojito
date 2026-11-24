# AI translation automation locale exclusions

An included repository can exclude individual locales from AI translation automation. Configure
this under **Settings → System → AI translation automation**, alongside the existing repository
selection, and save with the rest of the automation settings.

All configured exclusions are shown together with their repository names and locale tags, including
after reloading the page. Use **Add repository** to configure another repository, **Edit** to change
its excluded locales, or **Remove** to clear only that repository's rule. These changes are drafts
until the page's **Save** action succeeds.

The locale selector shows the selected repository's target locales and any existing exclusions.
**Show all locales** allows a language to be excluded before it is enabled on the repository.
Clearing the selection includes all of that repository's target locales again. Rules remain saved
and visible as inactive when a repository is temporarily removed from the automation's scope.
Rules for unavailable repositories remain visible by repository ID. Neither scope changes nor
editing another repository silently deletes these rules.

## Behavior

- Scheduled runs and the automation page's **Run now** apply the same exclusions.
- Matching uses exact canonical locale tags: excluding `fr` does not exclude `fr-CA`.
- Other repositories and direct manual AI translation runs are unaffected. JSON-config localization
  automation, human translation, locale inheritance, and AI Review retain their existing behavior.
- Repository include/exclude selection still determines which repositories can run. Locale rules
  only narrow that selection; they never add a repository to the automation.
- If every target locale is excluded, the scheduler creates no translation task for that repository.
- Locale selection is captured when a task is scheduled. Saving a rule does not cancel or rewrite
  tasks that are already queued or running.
- Saving automation settings makes included repositories eligible for reconsideration on the next
  run, even without a new translation change. This allows clearing an exclusion to resume existing
  untranslated work. The configuration check uses a completed run's creation time, so a task queued
  before the change cannot consume that update merely by starting later.

The existing eligibility checks still use completed runs from all AI Translate entry points.
Distinguishing direct manual and JSON-config runs from this automation is separate work; those runs
can still advance the shared repository watermark. A configuration save during a scheduling sweep
can also be masked by a later task created with that sweep's older settings snapshot. Tracking the
actual configuration version used by each run remains part of `AI-TRANSLATE-05`.

## Storage and API

Migration `V125__AI_Translate_Automation_Locale_Exclusions.sql` adds a nullable JSON-text column to
`ai_translate_automation_config`. Existing rows behave as an empty map. The existing admin-only
`GET` and `PUT /api/ai-translate/automation` carry `excludedLocaleTagsByRepositoryId`, for example:

```json
{ "excludedLocaleTagsByRepositoryId": { "42": ["fr"] } }
```

Writes validate repository IDs and canonicalize locale tags against Mojito's locale catalog.
An empty map clears all locale rules. Omitting the field preserves saved rules for compatibility
with existing clients. The schema migration must be applied with the backend release.

## Repository translation context

**Settings → System → Repository settings → Translation context** manages `USAGES`, `ASSET`,
`ID_PREFIX`, and `NONE` choices for the selected repository, with its own save and reset. The
automation page links to Repository settings. These defaults apply to direct requests that inherit the repository default,
JSON-config localization automation, scheduled runs, and **Run now**. An explicit request choice
takes precedence. Context choices apply independently of the automation scope, and changing that
scope preserves them. **Use server default** restores the deployment fallback, or `USAGES` when none is
configured. Saving uses the same eligibility reconsideration described above; already queued tasks
keep their captured mode.

Migration `V130__AI_Translate_Repository_Context.sql` adds
`related_strings_type_by_repository_id_json` to `ai_translate_automation_config`. Together with
`V131__Asset_Text_Unit_Context_Position.sql`, it follows the released V129 generation settings
migration so existing databases can apply the context changes in order. The column uses the existing
JSON-text storage pattern, with repository IDs as keys and context modes as values. The admin-only
`GET` and `PUT /api/repositories/{id}/translation-context` endpoint owns context updates:

```json
{ "overrideMode": "ASSET" }
```

Send `{"overrideMode": null}` to clear only the selected repository's override; omitting the field
is rejected. Responses include `overrideMode`, `fallbackMode`, `fallbackSource`, `effectiveMode`, and
`effectiveSource`, distinguishing repository, deployment, and built-in defaults. New choices require
a current repository and a supported mode. Other entries, including unavailable repositories, remain
untouched.

Automation responses retain `relatedStringsTypeByRepositoryId` for compatibility. Automation PUT
preserves context when that field is omitted. An unchanged map is accepted as a no-op; a differing
map returns HTTP 409 with guidance to reload and use Repository settings. This prevents an old
automation-page draft from overwriting a newer repository choice.

Both writers register the shared settings revision before reading configuration or repository
membership. V133 creates the seeded `translation_locale_settings` row with `row_version`. A conditional
revision increment before commit rejects a concurrent settings change and rolls back configuration,
membership, and history together. Repository create/delete, global and repository locale/generation
settings, integrity configuration, and automation writers participate; ordinary translation writes do
not use this settings revision. Conflicts require a reload and explicit retry. V132 still seeds disabled
automation defaults only when the table is empty. Apply the migrations before the matching backend,
and complete the backend rollout before editing settings: older instances do not participate in this
writer protocol. No pessimistic settings reads are used; conditional writes take normal database
write locks until the transaction ends.
Missing or multiple configuration rows are errors rather than silently
creating or selecting another configuration. Context changes advance the existing configuration
modification date without rescheduling cron. The existing eligibility limitations above still apply.
See [AI translation quality](032-ai-translation-quality.md#repository-context-defaults) for resolution
order and context boundaries.

## Validation

Database-independent service and scheduler tests cover normalization, per-repository scope,
exact-locale matching, all-locales-excluded handling, settings changes, and old-client updates.
Frontend behavior tests cover repository selection, saved exclusions, context inheritance and `NONE`,
independent saves, draft preservation, and automation saves omitting context. Isolated HSQL tests cover
migration initialization, persisted context, and concurrent configuration writers. The local settings
page is checked in the browser using synthetic data. Applying migrations to a deployed database and
exercising deployed automation remain release-time checks.
