# Per-translation update policies

An update policy belongs to a text unit and target locale, independently from its
review status. An accepted translation can still use any of these policies.

| Policy | Explicit editor changes | Imports and automatic replacement |
| --- | --- | --- |
| `NORMAL` | Allowed with existing permissions and validation | Allowed for requested units |
| `PRESERVE` | Allowed, including explicit deletion or rollback | A first translation is allowed; an existing target is retained |
| `READ_ONLY` | Unlock before changing the target, comment, inclusion or status, or deleting it | No target writes, including a first translation |

A no-op save does not change the target and remains valid. Review and generation
may still produce suggestions; a generated candidate does not authorize a write.
The initial implementation enforces policy at apply time rather than eliminating
all generation calls for protected units. Unselected neighboring translations
remain context, never an implicit request to rewrite them.

The policy follows the exact stored text-unit identity and locale. If a source
update creates a different text unit, it does not automatically inherit the old
unit's policy. Policy inheritance across source replacements is separate work.

## Storage and changes

`TMTextUnitCurrentVariant.updatePolicy` stores the policy, including when the
current target is null. V137 initializes existing rows to `NORMAL`. A missing row
also means `NORMAL`; saving another policy creates a current row with no target.
Deleting a translation retains its policy. Envers records changes to the policy,
but target rollback uses the present policy rather than restoring a historical
policy. Read-only targets are skipped during rollback.

`GET /api/textunits/{id}/update-policy?localeId=...` returns the effective policy.
`PUT` accepts `expectedUpdatePolicy` and `updatePolicy`. Existing locale-edit
permissions govern changes, including unlocking. A stale expected policy returns
409. The Details editor loads policy separately from its target draft and offers
an explicit Apply policy action; saving policy does not save or reset draft text.

Target writes and policy changes register the same source/locale revision before
reading policy or current translation state. Conditional revision updates at commit
reject concurrent changes and roll back the stale write, including first creation.
Unrelated locales do not share a parent-source lock. Policy is read again inside
the write transaction, so a policy applied while an AI request is running is
respected when the candidate is imported. Import and
reuse paths distinguish automatic writes from explicit editor operations. Skipped
AI/import writes are reported without attaching an imported-candidate receipt to
the retained target.

Online AI and bulk import report these writes as skipped. The legacy provider
Batch path uses its existing import-error diagnostics for policy skips and marks
the batch processed, without retrying the protected write.

## Boundaries and rollout

Deploy the migration and matching backend before the new editor. The frontend
disables translation editing when policy cannot be loaded; older editors rely on
server enforcement and may show the server conflict rather than a disabled control.
Repository/source deletion and direct database maintenance are outside this
translation-edit policy.

This does not implement automatic dependent-neighbor suggestions or general
source/context freshness checks for AI output. `NORMAL` is not permission to apply
a stale candidate; the remaining generation-time baseline work is tracked in
AI-TRANSLATE-06. Import throughput and multi-row contention should be measured on
production database engines; local mock/in-memory checks are not that evidence.
