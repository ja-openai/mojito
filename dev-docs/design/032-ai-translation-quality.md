# AI Translation and Review Quality

The [contextual translation redesign](041-contextual-ai-translation.md) proposes
a shared evidence contract for generation, review and replay, including product
scopes across resource bundles, PR feedback and concurrent updates. Its
[audited synthetic pilot](../investigations/2026-11-05-translation-context-pilot.md)
motivates experiments; it does not establish production superiority or change
the implemented contracts below.

## Intended outcome

Generate faithful, natural translations with the available source and terminology context. Reject
incomplete or misassigned model output before importing it. Use review to identify concrete defects
and unresolved ambiguity, while preserving good translations and existing human approval decisions.

## Generation and validation

1. Compose the translation prompt with locale guidance, matched source rules, parsed plural guidance,
   source descriptions, related strings, screenshots where available, and matched glossary terms.
   Glossary payloads include only usable targets for the requested locale or explicit
   do-not-translate terms, which can retain their source spelling. Missing, blank, and
   excluded/rejected targets do not provide translation guidance. Source-only metadata remains
   available to glossary matching and UI; see `011-glossary-workspace.md`.
2. Ask for meaning-preserving, idiomatic wording. Source length is not an implicit character limit;
   negation, conditions, quantities, names, and units take priority over brevity. Input context must
   not become invented claims or persuasive additions. Protected ICU/MF2 and markup structure remain
   part of the translation contract.
3. Keep each single-output translation mode to one source per request, even when several sources
   share a screenshot. `TARGET_ONLY_NEW` can group sources because its output carries text-unit IDs.
   Legacy Batch uses a matching one-ID wrapper for that mode.
4. Require complete provider output and the exact expected target membership. Reject missing, extra,
   duplicate, or null IDs and empty targets for nonempty sources before changing candidate DTOs or
   marking a successful lineage response. A `WITH_REVIEW` response must echo the correct source;
   its confidence cannot override that check.
5. Keep existing importer integrity checks, lineage, attribution, and explicitly requested import
   status semantics. The default remains human review needed. These changes introduce no
   confidence-based automatic approval and no unconditional second model call.

Before validation and import, AI Translate replaces target boundary whitespace with the source's
exact leading and trailing whitespace. Restoration uses Java's `Character.isWhitespace` semantics,
preserves interior and non-breaking spaces, and is idempotent when a target already has boundaries.

The separate OpenAI MT engine also uses configured reasoning/verbosity/speed, checks completion,
rejects unexpected membership and empty output, and preserves its placeholder-encoding path.

### Repository context defaults

AI Translate resolves related-string context in this order: explicit request choice (including
`NONE`), the database override keyed by repository ID, the fallback deployment property
`l10n.ai-translate.related-strings-type-by-repository[repository-name]`, then `USAGES`.
Both maps are empty by default. Configure database overrides in **Settings → System → Repository
settings → Translation context**, using that section's **Save** action. The
nullable JSON-text column `ai_translate_automation_config.related_strings_type_by_repository_id_json`
is added by migration V130. Choices are independent of the automation's repository scope and remain
saved when that scope changes. **Use server default** removes the choice and restores the deployment
fallback or `USAGES`; `NONE` is an explicit choice. The section shows the fallback and effective mode.
Its narrow repository endpoint updates only that repository's override. Automation settings saves
preserve context choices; stale legacy context-map writes are rejected. Manual requests,
scheduled automation, and automation's **Run now** capture the resolved mode in their queued input
and run history. UI and CLI defaults inherit server resolution instead of sending an explicit
`USAGES` choice.

For online `TARGET_ONLY_NEW`, `ASSET` uses shared, aligned source/target context
for extracted and virtual assets. It groups compatible selected units and
includes the complete asset when it fits. Current MDX template order, explicit
virtual positions, and source-file usage occurrences can enrich that context;
none is required to supply bilingual references. Larger requests use relevant
neighbors where positions are reliable, or selected-only context with explicit
partial/unavailable coverage. Unselected units never enter the importer. See
[document translation](040-ai-document-translation.md) for provenance, selection,
size limits, and quality evaluation. Screenshot, source-rule, and plural-guidance
boundaries still split requests.

Legacy Batch and single-output modes retain source-only `ASSET` context: other
strings/comments from the merged asset extraction, sorted by name then ID and
retaining a prefix within an estimated 10,000 characters. That path is not
proximity selection. `USAGES` and `ID_PREFIX` remain unchanged. Online and legacy
Batch execution use the same mode-resolution settings, with these execution
capabilities distinguished.
See the [configuration reference](../../docs/_docs/refs/configurations.md#ai-translation-context)
for modes, matching rules, examples, and automation eligibility limits.

### Locale-specific plural guidance

AI Translate parses source messages before requesting translations. For embedded ICU `plural` and
`selectordinal` arguments and supported MF2 numeric selectors, the prompt names the target locale's
ICU plural categories and their count, separately for cardinal and ordinal selection. For example,
Arabic cardinal guidance lists `zero, one, two, few, many, other`. The model must cover all listed
categories while preserving variables, exact-number branches, offsets, and branch conditions.
MF2 keeps its `*` fallback; adding plural categories must preserve the other selector dimensions.

Plain text, string selection, and messages that cannot be parsed do not receive guessed plural
instructions. No-batch requests group only strings with the same plural guidance as well as the
same source-rule matches and screenshot. Legacy Batch adds this guidance to each individual
request line. No-batch generated instructions remain visible in the existing request lineage.

Embedded-message guidance uses the installed ICU data, including current French `many`, through
an explicit message-format lookup. The older database/gettext keyword policy in
`014-icu-cldr-plural-policy.md` remains separate. Both online and legacy Batch requests include
managed locale suffixes (exact locale-tag lookup, without new parent-locale inheritance).

### Candidate validation and one repair attempt

`l10n.ai-translate.message-format-validation-enabled` defaults to `false`. Set it to `true` in
deployment configuration and restart the application to enable the candidate policy below. This is
normal Spring configuration, not a live toggle. With the default, AI Translate skips these ICU/MF2
candidate checks, their warning comments, and online/Batch candidate repair requests. Locale/plural
prompts, response completion/identity/nonempty checks, and existing importer integrity checks remain
active. Repair batches already queued in the poll job continue polling and import through the
ordinary importer; disabling the policy does not abandon them or create another repair attempt.

When enabled, AI Translate evaluates recognized ICU/MF2 source and target messages before changing
candidate DTOs or importing them, using the existing normalized translation-integrity diagnostic
types. This is a generation policy; repository-specific save/import checks remain in place, and human
save rules are unchanged. Plain text and unrecognized formats do not acquire guessed ICU syntax
requirements.

- Definite target syntax, input/selector contract, fallback, exact-case, and supported locale plural
  coverage errors reject the candidate and qualify for one model repair request.
- Source errors reject the candidate without retry. Unsupported/custom/dynamic selection semantics,
  unavailable locale data, and bounded analysis limits produce explicit review findings instead of
  invented coverage claims.
- Missing rendered information is a review warning. A count may be expressed naturally in words in
  a fixed-quantity form, while retaining its selector. Category names alone do not prove a fixed
  quantity; the evaluator uses locale rules and understood numeric semantics. Names, dates, amounts,
  links, and other information do not receive a blanket locale-based exemption.
- Findings on accepted candidates are retained in an AI Translate warning comment. Existing
  repository integrity settings still run during import and may impose further requirements.

Online repair requests contain only the failed string, its previous candidate, and target error
codes/details. They preserve the original source description, glossary, related strings, screenshot,
locale/source-rule/ad hoc instructions, model settings, output schema, and timeout. They have separate
request/response lineage, failure status, and token usage; successful peers are not retranslated.
The repaired response repeats completion, identity, nonempty-target, and MessageFormat checks. A
second candidate-validation failure leaves the existing target, status, comments, and attribution
untouched and appears in the run report. Warnings alone never cause a repair call.

Legacy Batch uses the same preflight and creates one follow-up provider Batch containing only failed
strings. Repair request lines retain their original uploaded request bodies plus diagnostic feedback,
with missing/blank non-DNT glossary targets removed and missing/blank DNT targets replaced by source
spelling. Managed settings are not reread during repair; a nonblank target already stored by an old
request is not revalidated against current glossary data. The existing poll job carries the follow-up batch and
its attempt marker. Errors after repair are terminal. Original input IDs also bound response
membership: duplicate or unexpected IDs reject the output before mutation, and missing results are
reported. No synchronous online fallback is introduced into Batch processing.

A permanent blob marker records the repair submission as pending before contacting the provider,
then stores the created batch response. Replaying the original import reuses that response. An
unresolved pending marker stops automatic resubmission and reports the uncertain outcome. The
helper serializes callers in one process; the blob interface has no atomic create operation, so
simultaneous first submissions from separate processes are not guaranteed to run exactly once.
The repair copies the original DTO snapshot into a separate permanent blob and carries its new
key, keeping it available throughout the provider's 24-hour window and later import replay.
Database temporary-blob expiry uses creation time; overwriting the old snapshot would not extend
it, and the default temporary retention can expire before the full Batch processing window ends.

Complete category coverage does not require distinct wording in every branch. Translation-memory
and exported message compression are unchanged; any later optimization must preserve runtime
selection semantics and should be justified by measured file size. Deterministic acceptance does
not establish linguistic quality.

Before enabling the candidate policy, add regression coverage and fix false rejections of valid
nested/reordered ICU selectors and MF2 exact-number/category branches, inherited MF2 formatter-option
changes that escape validation, and invalid built-in ICU formatter syntax that passes validation.
Consolidate shared read-only integrity checking separately from AI generation requirements such as
complete locale category coverage. Extend the existing attempt/lineage tracking to distinguish
provider transport retries, candidate repairs, and import failures, including their budgets and
outcomes. These remain separate work while the policy is disabled.

## Reasoning and speed

AI Translate, background/legacy AI Review, and OpenAI MT default to `gpt-5.6-sol`, `max` reasoning,
`low` verbosity, and standard (`default`) online processing. Background review settings are also
shared by glossary AI extraction/review. Deployment properties can override these defaults:

```properties
l10n.ai-translate.responses.reasoning-effort=max
l10n.ai-translate.responses.text-verbosity=low
l10n.ai-translate.responses.service-tier=default
l10n.ai-review.responses.reasoning-effort=max
l10n.ai-review.responses.text-verbosity=low
l10n.ai-review.responses.service-tier=default
```

Interactive Review Project and text-unit details use a six-speed slider beside **AI Chat Review**:
**Fastest** (Luna / `none`), **Fast** (Sol / `none`), **Balanced** (Astra / `low`, account default),
**Thorough** (Astra / `medium`), **Deep** (Astra / `high`), and **Ultra** (Astra / `max`). The UI hides
provider model names. All six presets request API Fast mode via `service-tier=priority`, independently
of reasoning effort. These are intended speed/effort choices, not measured latency or quality claims.

Each model/effort/tier mapping is configurable under `l10n.ai-review.interactive.presets.<id>`;
see `010-ai-observability.md` for exact property names and defaults. The account stores a preset ID,
and the client sends that ID without overriding its model or effort. Submission freezes the resolved
model, effort, and service tier with the authenticated actor before queuing the job. Later preference
or configuration changes do not alter an in-flight request. Usage retains both the preset ID and
actual provider settings. Older explicit profile/effort requests and already queued legacy jobs
remain compatible with their existing configuration path.

The same popup contains an independent **Automatic review** toggle. Changing speed preserves the
automatic-review setting; toggling automatic review preserves the preset. With automatic review off
and no conversation yet, the chat row's single button is **Review** when the input is empty or
whitespace. This runs one review with the selected preset and leaves automatic review off. Typing
switches that button to **Ask**, which remains the action after a conversation starts.
Saving a different preset clears the conversation and discards stale responses from the previous
selection. Text verbosity still uses the shared response setting above. Background review, glossary
AI, and AI Translate keep their existing model and processing configuration.

`fast` and `priority` are API aliases. Deployments with access to `ultrafast` processing for
`gpt-5.6-sol` can set both service-tier properties to `ultrafast` while keeping reasoning at `max`.
This access-controlled tier is an explicit deployment choice. The actual returned `service_tier`
is retained independently of the requested tier and must be checked to confirm the served tier.
Provider Batch uses its own scheduling and omits online tiers. Legacy translation Batch forwards
reasoning for the verified `gpt-5.6-sol` and `gpt-5.6` model names; older model overrides retain their
prior omitted-reasoning behavior. Legacy source-rule partitioning remains a separate backlog item.

Timeouts explicitly support `xhigh` and `max` with configurable multipliers of 8 and 12. They must not
fall back to the `none` multiplier. The adaptive limit remains 300 seconds by default; explicit
AI Translate request timeouts keep their existing semantics. These are engineering budgets, not
promises about model latency. The client extracts only message text, safely skipping reasoning
items that have no message content.

Interactive review starts a bounded asynchronous provider request and returns a pollable task ID.
Completion saves output before marking the task finished. New reviews do not use Quartz or wait
in a durable queue; a server restart can fail a request for the reviewer to retry. See
`010-ai-observability.md` for admission limits, deadlines, retention, and cancellation behavior.

The API has no `reasoning.effort=ultra`. Application Ultra mode adds automatic subagents to maximum
reasoning. With candidate validation enabled, generation can make one bounded structural repair
request; review remains a single model step.
This does not claim to
reproduce that orchestration. See the official [model guidance](https://developers.openai.com/api/docs/guides/latest-model)
and [Fast mode contract](https://developers.openai.com/api/docs/guides/fast-mode).

## Review where it adds value

The shared review process checks meaning, required terminology, locale grammar, and protected
structure before proposing a correction. Batch review and the interactive **Corrections only** style
return a valid target verbatim, including meaningful surrounding whitespace. In that style,
alternatives require a real ambiguity or an explicit request. The interactive default is
**Corrections + alternatives**, which also offers two distinct useful candidate wordings when
possible, including for an acceptable original translation. Optional wording never constitutes a
defect; the original translation is assessed independently from the candidates. The rating
rubric distinguishes substantive defects, minor actionable defects, and no identified defect;
no score constitutes approval.

Review results distinguish **Change suggested**, **No change suggested**, and **Review needed**.
When only optional alternatives accompany a valid original, the heading is **No correction suggested**
and the original assessment remains visible. Candidate labels distinguish
**Suggested correction** from **Alternative wording**. Corrections show the specific explanation
once; no-change results use the original-target explanation, falling back to the message or review.
Each response retains the exact target submitted for review. Its assessment, explanation, and
candidate list stay fixed while the draft changes. A returned copy of that reviewed wording is
omitted from the candidate list; Reset already restores the saved translation. Its confidence stays
in the result heading under **Reviewed wording**, so edits do not appear to receive a new rating.
Other proposed translations remain visible, including whitespace-only changes. A candidate matching
the current draft shows **Selected** in the same space as **Use**, avoiding layout changes when
applying or undoing a suggestion. **Show score** defaults on and displays the model's
`confidenceLevel` (0-100) as a compact numeric pill beside each candidate and beside the reviewed
wording when available. An accessible label identifies the value as model confidence; the visible pill
contains only the number. The information icon beside **Show score** in the settings dropdown explains
on hover, focus, or click that this is self-reported model confidence, not a translation quality rating
or a calibrated probability. The separate 0-2 defect rating is not displayed as confidence.
Hiding scores changes presentation only and does not request another review. Follow-ups with assessments or
suggestions use the same layout; ordinary chat replies remain visible. Errors and retry behavior
remain unchanged.

Background, Batch, and single-item fallback reviews receive repository-scoped glossary context and
locale guidance. Requested source-only review modes keep their own input and output schema.
Interactive pages retain their existing warning/glossary context path.

Review Project interactive AI review separates non-breaking-space presence from quality warnings.
NBSP (`U+00A0`) and narrow NBSP (`U+202F`) are sent as neutral character observations with total
counts and up to 20 one-based Unicode code point positions per type in the raw target. The model
must assess placement using the locale, surrounding text, and supplied style guidance, explain a
specific misuse before proposing a correction, and preserve valid non-breaking spaces. Absence
from the source does not by itself make a target space erroneous. Existing boundary-whitespace,
repeated-space, tab, control, and other warnings still reach the model independently.

The same context builder runs for initial review, chat follow-up, and retry using that request's
target. Review Project and text-unit details now use live review for every request, including
targets without page context. Legacy precomputed rows lack model/settings provenance and cannot
be safely attributed to the selected preset.
The Review Project UI also treats NBSP/NNBSP presence as neutral information. A non-warning
inspection button keeps both character types visible to plain-editor users, with labeled markers
in the whitespace preview. When actual warnings coexist, the same dialog shows the character
information separately and counts only warnings. Boundary-whitespace mismatches still warn and
highlight the affected spaces. Saved text, save-time integrity checks, and Hidden chars Auto/All/Off
are unchanged. Deterministic locale-specific typography checks remain separate design work; no
per-locale rule table is added.

Do-not-translate terms retain an approved locale-specific target when one exists; the source is
only the fallback. Responses output must be complete and contain message text before it can become
a suggestion or cached review, even when a partial response contains parseable JSON. Legacy
Chat Completions review imports retain their existing format handling.

The legacy proto API still maps new `for-frontend` precompute work to `for-frontend-v2`. Old rows
remain stored, old in-flight batches keep their import namespace, and cache-only lookups never
initiate provider work. That boundary does not provide continuous glossary/prompt/model/settings
freshness. Re-enabling cache use in the interactive pages requires those checks and compatible
page-context provenance; a scoped background precompute trigger remains pending.

The widget uses the same bordered result layout for each outcome. Review text uses readable body
type, proposed translations align with the result heading, and Use buttons remain visible without
hover. The speed control sits beside the section heading and opens the six-preset slider,
**Review style** selector, **Show score** checkbox, and **Automatic review** toggle. These account
preferences are saved independently. Changing style invalidates the prior review context, but
does not enable automatic review for an opted-out user. It remains available when collapsed and
shows **Auto off** when paused.

## Quality evidence and next decision

The automated regression suite covers output identity, incomplete response handling, source
isolation, do-not-translate metadata, reasoning/speed serialization, deadlines, context propagation,
and cache provenance. These tests do not establish better linguistic quality or prove that review
can be removed.

`ai_review_request_usage` (migration V109) records requester, selected/resolved settings, request
category, and execution outcome/timing. Migration V110 adds request and response snapshots for
internal inspection; existing rows have no transcript backfill. Recording is best effort and counts
logical review executions rather than individual provider retries. It supports adoption and
latency analysis, including automatic versus follow-up use. The request snapshot records the
resolved review style. It supplies no human linguistic judgment. Voluntary preset selection is not
a randomized quality experiment.

Before rollout claims, select a fixed set of human-reviewed examples covering ambiguous UI strings,
negation/conditions, quantities, glossary and do-not-translate terms, regional wording, ICU/MF2
plural coverage (including cardinal/ordinal rules, exact-number cases, and MF2 selector combinations),
markup/placeholders, and legitimate source expansion. Compare old/new prompts at the same effort,
then compare medium/high/max using the selected prompt. Blind the candidate order for human review.
Track meaning errors, terminology/structure errors, unnecessary rewrites, unresolved ambiguity,
completion/timeout rate, latency, and the actual served tier. Use the existing Learning view for
matched locale/repository follow-up; its observational cohorts are not a randomized comparison.

Use `029-ai-translation-feedback-evaluation.md` for interpretation and promotion boundaries. Additional
model passes or automatic review selection should follow measured defects and reviewer outcomes,
rather than a model's self-reported confidence.
