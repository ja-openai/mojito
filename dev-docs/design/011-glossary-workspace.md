# Glossary Workspace

## Purpose

Mojito now has a first-class glossary system for terminology management across
translation, review, and AI-assisted workflows. A glossary is the user-facing
terminology object; its source and localized term strings are stored on normal
Mojito TM primitives through a managed backing repository and one canonical
virtual asset.

This document is the current design note for that system. It replaces the older
foundation, workspace, and readiness snapshots that were written while the
feature shape was still moving.

## Current Shape

### Product surfaces

- `/glossaries` is the shared glossary directory, where admins can create glossaries.
- `/glossaries/:glossaryId` is the daily term workspace.
- `/settings/admin/glossaries` and `/settings/system/glossaries` redirect to
  `/glossaries`, preserving query parameters.
- `/glossaries/:glossaryId/settings` owns name, description, enabled state,
  locales, and applicability.

The workspace owns term operations. Settings should not duplicate term curation.

### Terminology review projects

The **Terminology** label in ordinary project creation (`TERMINOLOGY_CLEANUP`)
uses the same translation review workflow as Normal, Emergency, and Bug Fix.

The legacy source-term type (`TERMINOLOGY`) is displayed as **Glossary review**
and is created from the glossary workspace. Its Advisor/Decider workflow and
existing projects are unchanged. `TERM_CANDIDATE` reviews are also unchanged.
No database migration is required.

Deploy matching backend and frontend versions before creating `TERMINOLOGY_CLEANUP`
projects. Older backend versions read this new stored type as `UNKNOWN`, and
editing those projects on an older version can overwrite their type. Check for
these projects before rolling back; an older binary alone does not preserve the
new type's behavior.

### Workspace layout

The glossary workspace is a two-pane surface:

- left pane: searchable, selectable term table and extraction queue
- right pane: selected term detail editor
- split handle: resize, collapse detail, and restore table focus
- mobile/narrow layout: stacked instead of resizable

The term table supports:

- text search that defaults to source terms, with a field selector for source,
  target, definition, references, or all
- status filtering
- multi-locale columns
- an automatic visible-locale cap of five columns
- manual column-limit override for larger locale selections
- result limit controls
- import/export actions in the secondary bar
- compact row metadata under the source term
- row-level Workbench deep links scoped to the clicked term

Source and translation column sizing changes with the visible locale count so a
single-locale table does not waste the translation area.

### Import and export

Glossary exchange is JSON-only.

- `GET /api/glossaries/{id}/export?format=json`
- `POST /api/glossaries/{id}/import`

The UI exposes import/export from the glossary workspace, not settings. JSON is
the canonical round-trip format because it can preserve one term with multiple
translations without flattening data into one row per locale.

The exported shape is term-centric:

```json
{
  "glossary": {
    "id": 4,
    "name": "g4",
    "description": null,
    "enabled": true,
    "priority": 0,
    "scopeMode": "GLOBAL"
  },
  "terms": [
    {
      "termKey": "github",
      "source": "GitHub",
      "definition": null,
      "partOfSpeech": null,
      "termType": "BRAND",
      "enforcement": "SOFT",
      "status": "CANDIDATE",
      "provenance": "MANUAL",
      "caseSensitive": false,
      "doNotTranslate": true,
      "translations": [
        {
          "localeTag": "fr-FR",
          "target": "GitHub",
          "targetComment": null
        }
      ]
    }
  ]
}
```

Import still accepts the older `entries` array shape for compatibility, but new
exports should use `terms`.

CSV was intentionally removed from this slice. If spreadsheet editing becomes
important later, it should be added as an explicit flattened utility format, not
as the primary interchange contract.

## Data Model

### Glossary identity

`Glossary` stores:

- name, description, enabled state, priority, source locale
- scope mode: global or selected repositories
- included and excluded consuming repositories
- managed backing repository
- canonical glossary asset path

The backing repository is visible and inspectable as a normal Mojito repository,
but glossary UX stays primary.

### Term storage

Term strings live in the backing repository:

- source term: source `TMTextUnit`
- localized term: current `TMTextUnitVariant`
- canonical asset: one glossary virtual asset per glossary

Structured term metadata lives outside TM text-unit comments:

- definition
- part of speech
- term type
- enforcement
- status
- provenance
- case-sensitive flag
- do-not-translate flag

This keeps glossary strings compatible with existing TM storage while avoiding a
second translation store.

The term editor shows `Created by` from the current backing source text unit's
existing creator, using a display name or username fallback. If no creator is
recorded, it shows `Unknown`. This read-only attribution is also returned as
`sourceCreatedBy` in term API responses. Replacing the source text unit can change
the displayed creator; this field does not track the original glossary-term
creator or subsequent metadata and translation editors.

### References

The backend model is still named `GlossaryTermEvidence`, but the UI should prefer
"References" where the user-facing label is not constrained by API names.

Supported reference types:

- screenshot
- string usage
- code reference
- note

These records explain why a term exists or where it was observed. They are not
part of the translation-storage model.

The term editor presents plain note references in a dedicated `Decision notes`
section, where users explain why a source term was added or changed. Users can
add, edit, and remove notes with the same permissions and save action as other
term metadata. HTTP(S) document and Slack links pasted into notes appear as
clickable supporting links. Read-only users can read notes and open their links.
Every editor Save, Submit candidate, and Replace action opens a
confirmation with an optional decision note and supporting links. A nonblank note
is appended to the term's existing notes in the same request. Cancelling leaves
the editor unchanged; a failed save keeps the note available for retry. Source
replacement keeps its translation-copy options in that same confirmation.
Quick candidate acceptance, bulk actions, and imports keep their existing flow.

These editable term-level notes reuse `NOTE` reference storage and the existing
1,024-character caption limit; they are not a per-change audit history.

Observed usage, code references, and screenshots remain in the compact
`References` section. Existing reference types and import/export storage are
preserved without exposing raw backend enum names or a prominent screenshot
dropzone.

## Term Lifecycle

### Status

Terms use explicit status values:

- `CANDIDATE`
- `APPROVED`
- `DEPRECATED`
- `REJECTED`

New manual terms start as `CANDIDATE`. Candidate terms can be reviewed in the
workspace and then approved, rejected, deprecated, or edited.

### Roles

- Admin: lifecycle settings, direct edits, extraction, import/export
- PM: direct term edits, extraction, candidate review
- Translator/linguist: read glossary workspace and propose candidate terms with
  translations for locales they can edit

Locale edit checks reuse existing Mojito locale permissions.

## Extraction

Candidate extraction has two layers:

- deterministic recall scans selected repositories, groups normalized source
  candidates, counts occurrences, and collects examples
- AI refinement filters generic noise and suggests term metadata when the review
  AI client is configured

If AI is unavailable, extraction still returns deterministic candidates.

Extraction results are review input, not auto-approved glossary content.

## Matching And Review Integration

Glossary matching is shared by MT and review surfaces.

Current matching is lexical:

- exact / case-sensitive behavior when requested
- case-insensitive matching
- All glossaries try a simple trailing-`s` match, such as `widget` in `widgets`.
  The final word must contain at least two ASCII letters before the `s`. The
  matcher skips `ss`/`us`/`is` endings and respects word boundaries and case
  sensitivity. Literal matches for the same span take precedence. AI review
  receives the canonical term, the full plural span, and the `PLURAL_CANDIDATE`
  label so it can judge the match in context. The rule can match `new` in `news`
  and misses irregular plurals and `-ies` forms. Translation requests include a
  glossary constraint only when the source contains a literal match for the term.
- matched spans and matched text are carried in the result
- inline tag syntax is ignored when matching visible source text, so a term such
  as `Start trial` also matches `Start <link>trial</link>`; tag names and attribute
  values do not produce glossary matches
- returned spans remain offsets into the original source, and matched text keeps
  any markup inside that span

Block and self-closing tags separate matching segments so terms cannot be joined
across structural breaks or inline placeholders. This normalization is limited
to tag syntax; it does not decode entities or interpret ICU, MF2, or Markdown.
Matching remains lexical and can return overlapping terms. A short product name
can still match an ordinary word; phrase detection does not resolve that semantic
ambiguity.

The glossary details panel applies the same tag normalization to the current
translation before checking for a required translation or do-not-translate term.
Either check requires at least one literal occurrence in the source.
Markup inside the translated phrase therefore does not trigger a missing-term
warning, and words that occur only in tag syntax do not satisfy the check.

The review/workbench match endpoint resolves the enabled glossaries for each
repository, then reuses a process-local compiled matcher keyed by the ordered
effective glossary ids, their existing last-modified dates, and the target locale.
Repositories linked to the same glossaries and explicit lookups of one managed
glossary therefore share the same trie. Legacy repository-name lookup keeps a
separate repository+locale cache scope. The Caffeine cache holds at most 128
entries, defaults to a five-minute lifetime, and coalesces concurrent loads. The
lifetime can be configured with `l10n.glossary.cache.ttl` or the
`L10N_GLOSSARY_CACHE_TTL` environment variable.

Glossary configuration edits already update the glossary's last-modified date,
which the existing glossary-resolution query observes on every pod. Creating,
deleting, or changing glossary scope naturally changes the resolved glossary-id
list. Term, translation, and evidence changes are reconciled independently for
each glossary and target locale within the configured cache lifetime; changes
that do not modify the glossary itself may take up to the TTL to appear on
another pod. There is no glossary revision column, additional database write,
shared-row lock, global eviction, transaction callback, pub/sub dependency, or
AspectJ-dependent cache invalidation. The existing last-modified date has
one-second precision, so the bounded TTL remains the correctness backstop for
rapid configuration edits.

Managed-glossary cold loads hydrate source and target text-unit DTOs from the
existing `TEXT_UNIT_DTOS_CACHE` JSON/blob snapshots and refresh them with
`UpdateType.ALWAYS`, which incrementally applies the existing asset-version and
locale-specific `(last_modified_date, current_variant_id)` translation-watermark
checks before rebuilding the in-memory trie. Root-locale matching reuses its
already loaded source snapshot rather than fetching the same snapshot twice.
Glossary approval metadata and evidence remain authoritative MySQL reads. Legacy
repository-name lookups or missing locale metadata keep the existing
direct-search fallback.
When a managed glossary has no row for the requested locale, its source term
and definition remain available, but its preferred target and target comment
stay empty. This applies both to an absent locale and to an individual term
without a usable target. Null, blank, or excluded/rejected translations do not
provide preferred targets or target comments. The source-locale translation
must not become preferred terminology for another locale. Explicit
do-not-translate terms still use the source spelling when no usable target exists.

AI Translate omits source-only terms from `glossaryTerms` at the shared single-
and multi-text-unit request boundary, while retaining localized targets and
explicit do-not-translate terms. This covers modern translation and legacy
batch requests; batch repair replay also filters unusable targets from stored
input. Source metadata remains available to glossary UI and lexical matching.

`GlossaryWS.matchDuration` captures request timing, while
`GlossaryService.cache.lookup` and `GlossaryService.cache.loadDuration` measure
bounded-scope cache reuse and cold-load duration. Legacy AI translation batches
skip glossary loading entirely when the locale has no strings to translate.

Dedicated serialized trie snapshots are intentionally not used: the existing
JSON/blob DTO cache already supports cross-pod hydration and database delta
refresh without introducing a second serialization or invalidation contract.

Review project detail and text-unit detail can show matched glossary terms and
include glossary context in AI review requests. Missing or blank localized
targets are labeled as context only, with no required target wording and no
implied translation defect. Definitions and source notes remain available to
help assess meaning; supplied targets and explicit do-not-translate instructions
retain their existing constraints.

Matched-term cards order hard-enforced terms first (red stripe), soft-enforced
terms next (amber stripe), and recommendations (`REVIEW_ONLY`) last (gray stripe).
Each card also names its enforcement level so color is not the only cue. Missing
or unrecognized enforcement values appear after recommendations with a neutral
stripe and an explicit unspecified label. Repeated matches remain grouped by
term, with source-position order preserved within each enforcement group. This
presentation ordering does not change lexical matching, span positions, AI
context ordering, or enforcement behavior.

### Database Load And Latency Impact

Previously, every review/workbench glossary-match request and every AI
translation repository/locale run searched MySQL for the complete glossary
source and target text units, loaded approval metadata and evidence, and rebuilt
the same trie. Reviewing 500 strings against one glossary and locale could
therefore trigger roughly 500 complete glossary rebuilds. Multiple reviewers
multiplied the same database work, and interactive AI review waited for glossary
matching before submitting its model request.

Now those 500 requests normally share one compiled trie per pod, glossary scope,
and locale within the cache lifetime: roughly 499 of 500 complete rebuilds are
avoided, or 99.8% fewer full glossary rebuilds in that example. Concurrent
requests for the same scope share a single load. Translating 65 locales does not
update a shared glossary row or serialize the locale transactions; each locale
refreshes independently through its existing DTO-cache watermark. Increasing the
default TTL from 30 seconds to five minutes cuts time-based rebuilds by up to 10
times per active pod and locale. Managed-glossary cold loads reuse shared
JSON/blob text-unit snapshots instead of directly executing the former full
source and target text-unit searches.

If stricter cross-pod freshness is later needed, a best-effort pub/sub
notification can invalidate only the affected glossary+locale after a committed
write. The existing TTL and DTO-cache watermark must still reconcile missed
notifications; pub/sub is a latency optimization, not the source of truth.

This does not eliminate all database traffic: each request still resolves enabled
glossary/repository links, and a cold load still checks snapshot freshness and
loads authoritative approval metadata and evidence. The savings are the repeated
wide glossary scans, metadata/evidence hydration, and trie construction that
previously scaled with reviewed-string count and concurrent reviewers.

Future semantic matching should retrieve candidates and rerank them. It should
not silently enforce terminology without an approved glossary term.

## Workbench Relationship

Workbench remains the low-level repository/TM inspector. Glossary is the primary
terminology UX.

The glossary table links a clicked term into Workbench with:

- `tmTextUnitId`
- backing repository id
- selected locale tags

This keeps inspection precise without making users manage glossary content as raw
TM rows.

Workbench also detects rows from glossary backing repositories and shows a
compact glossary-term affordance that opens the clicked row back in the glossary
workspace.

When selected Workbench repositories include a glossary backing repository, the
standard Workbench filter includes a glossary status facet. It defaults to
approved terms, can be changed to all glossary statuses, and filters by
`GlossaryTermMetadata.status`; the all state does not require joining glossary
metadata.

## Follow-Ups

- Add readiness/audit signals: missing locale coverage, pending candidates,
  recent changes, and review state.
- Add configurable extraction noise controls and confidence thresholds.
- Cluster duplicate candidate proposals.
- Add semantic retrieval/reranking behind the existing match contract.
- Decide whether a flattened CSV utility export is worth supporting later.
