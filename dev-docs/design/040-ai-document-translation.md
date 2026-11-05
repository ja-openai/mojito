# Document context for AI translation

This note describes the implemented shared asset-context contract and its limits.
The broader [translation architecture](041-contextual-ai-translation.md) covers
document/product scopes, resource bundles, PR evidence, shared review snapshots,
update correctness and quality gates. Its
[synthetic pilot](../investigations/2026-11-05-translation-context-pilot.md) tests
context hypotheses, not production quality or safe routing thresholds.

## Intended behavior and implementation boundary

Translate the selected passages of a short page as part of one coherent document.
Supply the current source and available target text together, in document order,
so existing wording can guide terminology, references, and tone. On an initial
translation the selection can contain every unit. On later updates only selected
new or changed units are eligible for output and import; all other translations,
including human edits, remain reference material.

The implementation upgrades `ASSET` context for online `TARGET_ONLY_NEW` requests
for any extracted or virtual asset. Source/target alignment does not depend on a
file format, raw template, or known reading order. Small assets can supply all
current source and target units. Optional metadata makes their order explicit:
verified MDX templates, caller-supplied virtual positions, or source-file usage
occurrences. An unordered asset still supplies bilingual reference context; it
must not be presented as a coherent ordered document merely because its units
share an asset ID.

This introduces no separate context-mode switch. Legacy provider Batch and
single-output translation modes retain their existing context paths. Deployment
configuration and local implementation remain separate states.
See [AI translation quality](032-ai-translation-quality.md) for the existing
generation, validation, repair, and import contracts.

## One aligned document, one explicit selection

Use a list of aligned units, explicit ordering metadata where available, and a
separate list of selected IDs. This is the implemented representation; readable
anchored documents remain an alternative to evaluate below. Separate source and
target strings become difficult to align when a translation is missing, source text has changed, or repeated text occurs in the
document. An aligned list makes those cases explicit and lets the importer check
membership without reconstructing alignment from model output.

The request contract below uses synthetic content and illustrates MDX ordering.
For that ordering, `position` is the current parsed block ordinal, so skipped
opaque blocks can leave gaps. For explicit virtual order it is the caller's
position; otherwise it is `-1`, not a database-derived rank. `complete` means all
aligned units of this asset are present, not all raw template content or
recursively imported modules:

```json
{
  "locale": "fr",
  "selectedTextUnitIds": [102, 104],
  "document": {
    "assetId": 20,
    "branchId": 30,
    "assetExtractionId": 40,
    "sourceRevision": "0123456789abcdef0123456789abcdef",
    "coverage": "complete",
    "totalUnitCount": 4,
    "omittedUnitCount": 0,
    "order": "MDX_BLOCKS",
    "units": [
      {
        "tmTextUnitId": 101,
        "position": 0,
        "source": "Planning your visit",
        "existingTarget": {"content": "Préparer votre visite", "hasBrokenPlaceholders": false, "integrityCheckErrors": []},
        "targetState": "current",
        "structure": "heading:1",
        "glossaryTerms": []
      },
      {
        "tmTextUnitId": 102,
        "position": 1,
        "source": "The garden opens at nine.",
        "targetState": "missing",
        "structure": "paragraph:0",
        "glossaryTerms": []
      },
      {
        "tmTextUnitId": 103,
        "position": 2,
        "source": "Admission is free for children.",
        "existingTarget": {"content": "L’entrée est gratuite pour les enfants.", "hasBrokenPlaceholders": false, "integrityCheckErrors": []},
        "targetState": "current",
        "structure": "paragraph:0",
        "glossaryTerms": []
      },
      {
        "tmTextUnitId": 104,
        "position": 3,
        "source": "The garden closes at six.",
        "existingTarget": {"content": "Le jardin ferme à cinq heures.", "hasBrokenPlaceholders": false, "integrityCheckErrors": []},
        "targetState": "stale",
        "previousSource": "The garden closes at five.",
        "structure": "paragraph:0",
        "glossaryTerms": []
      }
    ]
  }
}
```

For a generic asset, `branchId` or `sourceRevision` may be absent. The actual
`assetExtractionId` still identifies the extraction read. `order: "UNKNOWN"`
means the payload list has no asserted reading order. `order: "SOURCE_USAGES"`
means units carry source-file occurrences such as:

```json
{
  "tmTextUnitId": 105,
  "position": -1,
  "source": "Continue",
  "occurrences": [
    {"scope": "settings/form.tsx", "line": 18, "column": 7},
    {"scope": "setup/confirm.tsx", "line": 42, "column": 5}
  ]
}
```

These are two occurrences of one translation identity, not two consecutive
paragraphs. The source and target text appear once, and output still contains at
most one target for that selected ID. Positions in different scopes cannot be
compared as one document order.

Descriptions, glossary matches, and available extraction metadata belong to
their units. Shared document content appears once per request, rather than in a
`relatedStrings` list repeated for every selected unit. The source and target are
data, not instructions. Preserve the existing locale, prompt-rule, plural,
placeholder, markup, whitespace, response-completion, and import checks.

An existing target is optional for a selected unit. A stale target is historical
reference, not a translation of the current source. Include `previousSource`
only when the system has a verified relationship to that target. Do not infer
that a target is current merely because it is nonempty; expose an unknown
relationship when reliable provenance is unavailable. Translation review status
is a separate concern from source/target alignment. The context provider obtains
`previousSource` through the current variant's persisted leveraging relationship.
A different prior source marks the pair stale. Without that provenance, targets
excluded from localized output, missing status, or marked translation needed
are unknown; a missing target is missing. These reference states do not replace
the ordinary importer's integrity checks.

The output remains `targets: [{tmTextUnitId, target}]` and must contain exactly
the selected IDs once each. Reject unexpected, missing, duplicate, or null IDs
before mutating candidates. Context-only IDs never enter the import set. This
boundary is enforced in code as well as requested in the prompt.

### Representation and prompt layout to evaluate

Quality is the primary evaluation goal. Start with the complete bilingual,
coherent document as the baseline when it fits the model's actual input budget,
then compare bounded local context. The implemented JSON form is one concrete,
testable representation; its engineering convenience is not evidence that it
produces better translations. The 32,768-byte bound below is an application
safeguard, not an established quality optimum.

Compare that aligned JSON with readable source and current-target documents
using stable passage anchors and a compact selected-ID list. Missing targets,
stale relationships, and prior sources still need explicit representation.
Use identical source/target content, model snapshot, instructions, and generation
settings so a representation comparison does not accidentally become a context
coverage comparison. Verify every anchor against the same extraction/source
snapshot before accepting a response. Neither variant may reconstruct identity
by matching repeated text alone.

Prompt serialization order is a separate concern from JSON object semantics.
The model receives an ordered token sequence, so changing field placement can
change the prompt even if a JSON consumer considers the objects equivalent.
An experimental layout is task instructions, document context, then a concise
selection/output reminder. The archived
[GPT-4.1 prompting guide](https://developers.openai.com/cookbook/examples/gpt4-1_prompting_guide)
reports benefits from instructions before and after long context and discusses
format-dependent results for document collections. Those observations are
model/task-specific, not proof that Markdown outperforms JSON for this translator.
Keep higher-priority task instructions distinct from source data and evaluate
layout changes on the configured model; the
[prompt-engineering guide](https://developers.openai.com/api/docs/guides/prompt-engineering)
emphasizes instruction roles and model-specific evaluation. The initial code
retains one inline JSON input, not this additional layout experiment.

Inline anchored Markdown and uploaded Markdown are both possible transports.
The [file-input guide](https://developers.openai.com/api/docs/guides/file-inputs)
documents Markdown input and processing of file content as model input. Upload
storage alone is not model context: content supplied through `input_file` still
occupies the request's context budget. Either transport must preserve the same
source/target snapshot and validate extracted text and anchors; no quality
advantage is established merely by choosing upload over inline text.

The hosted [File Search tool](https://developers.openai.com/api/docs/guides/tools-file-search)
provides semantic and keyword retrieval over configured vector stores. The API
hosts execution, but the application still creates/indexes the store and enables
the tool for a request. Retrieval brings selected results into context; it does
not certify that the whole bilingual document was supplied. A future retrieval
variant must preserve asset/branch/revision scope, align source and targets,
and report actual coverage. The implementation currently uses inline JSON and
neither uploads document files nor invokes File Search.

The [semantic retrieval investigation](../investigations/2026-11-05-semantic-translation-retrieval.md)
recommends comparing the same full bilingual document with and without approved
examples from other assets, with lexical retrieval as a control. Start with
application-controlled search over source records, then hydrate current target
translations and eligibility from Mojito before exposing references to the model.
Compare that with an isolated bilingual snapshot captured and fully indexed for
each document run, or reuse of a verified identical completed snapshot. Refreshing
once per run does not require uploading again for every selected unit or model call.
Fresh uploads preserve any source/target semantic staleness already in Mojito.
Another candidate is a periodic baseline plus recent saved changes, merged in the
application before context construction. Search the recent layer as well as the
baseline so newly relevant examples can be found before reindexing. An old file
plus a corrections file does not guarantee this behavior. Preserve membership,
order, approval and changes newer than the baseline's consolidation checkpoint.
Target-only edits need no source re-embedding; delayed source indexing can still
reduce recall. File-level filters and periodic refresh do not establish freshness.
Direct hosted File Search over mutable bilingual records bypasses this hydration
gate; a custom model-called search function can enforce it. Frozen corpora and
versioned stable guidance remain useful hosted-tool alternatives to evaluate.

The investigation also identifies a separate generation/import race: current
AI import has no generation-time expected-source/target check. A live retrieval
rollout needs transactional conflict handling for selected results and changed
reference dependencies. These additions are proposed, not part of the current
document context implementation. Retrieval never expands selected output/import
membership or automatically applies dependent-edit suggestions.

The [ChatGPT Enterprise upload guide](https://help.openai.com/en/articles/10029836-optimizing-file-uploads-in-chatgpt-enterprise)
describes combining text placed directly into context with additional content
retrieved from a private index. It documents a particular product workflow,
subject to change. It does not establish a universal translation algorithm,
prove one request processes an entire document, or define Mojito's API behavior.
Do not copy product-specific token figures into this translation contract.

## Context provenance and request grouping

Prefer extracted units for source/target alignment and translation identity.
Treat source identity and source order as different data. A stable unit ID can
retain its translation while moving to another position. An insertion in the
middle must not appear at the end merely because it has the newest database ID.
Neither database ID order nor lexical key order proves reading order.

The former source-only `ASSET` provider sorted by name and then ID and kept an
estimated 10,000-character prefix. `USAGES` still sorts by usage line, falling
back to asset-text-unit ID where a line is absent. Neither is a current-document
order contract. The online multi-unit `ASSET` path now uses shared bilingual
context and does not fall back to that arbitrary source-only prefix.

| Ordering source | What it establishes | Lifecycle and limits |
| --- | --- | --- |
| Current source template | The supported parser's current block order, type, depth, and line positions | MDX is one optional enrichment. Require the exact asset, branch, and source revision and match parsed identities/content to extraction rows. Reparse after insertions or reordering. Missing or unsupported templates leave generic context available without claiming template order. |
| Explicit virtual position | Caller-supplied order within one virtual asset | Optional `contextPosition` is independent of translation identity. Omission preserves an existing position; explicit null clears it. Submit fresh positions when units move or are inserted. Input array order, including replacement arrays, does not itself establish reading order. |
| Source usages | A path and optional line/column for each occurrence | Usages are refreshed from extraction input, including when unchanged identities move. Use current branch extraction rows, not merged cross-branch ordering. Keep repeated occurrences and file scopes separate. A path without a valid position does not establish proximity. |
| No reliable position | Bilingual asset reference without asserted reading order | Include the complete asset when it fits. A large unordered scope cannot supply defensible neighbors, so use selected units with explicit partial coverage rather than infer adjacency from names or IDs. |

Normal search DTOs can point to a merged extraction. The context query resolves
the current extraction for the selected branch separately. Virtual assets have
no branch and use their current successful extraction directly; a raw-source
hash is not required. A short repeatable-read query reads the aligned locale's
targets with the source rows and applies loading bounds. Source identity and the
selected existing target must match before the shared snapshot is used. Grouping
includes actual extraction identity even when `sourceRevision` is unavailable.
This is a context snapshot, not a lock against later source or target changes
during model generation.

Where an MDX blob exists, loading follows outside the metadata transaction. Its
hash must match the stored source revision and every translatable parsed block
must match the extraction by identity and source content before parser order is
used. This enriches the generic snapshot instead of making MDX an eligibility
requirement. Raw source does not replace aligned extracted identities.

The loading budget is 2,000 rows/parsed blocks, 10,000 usage occurrences, and
256,000 characters across row text and usages. An unavailable, mismatched, or
over-budget shared snapshot produces selected-only
context with `coverage: "unavailable"` and unknown total/omitted counts (`-1`).
That still carries selected source/target data without claiming complete asset
coverage. It does not reactivate the former alphabetical prefix. Loading bounded
occurrence scopes directly from larger catalogs is a separate scaling improvement.

Explicit asset order is asserted only when all units have distinct nonnegative
positions. Missing or conflicting positions leave asset order unknown; valid
usage occurrences may still provide narrower file context.

`SOURCE_USAGES` does not assert a single global reading order. Sort occurrences
within their own file by line/column and retain the scope in the request. A unit
used twice in a file or across files keeps each occurrence, but its bilingual
content is deduplicated. If distinct occurrences require distinct translations,
that is an identity/modeling issue that context selection cannot resolve.

Raw source can preserve useful headings, markup, and nontranslatable structure,
but can also contain code and unrelated metadata. Use it to recover structure
where the supported parser can align it to the exact extraction. Do not assume
a localized raw asset is already stored: the ordinary localization/export path
generates it from a template and current translations. Building the request from
aligned units avoids requiring a full pull/export operation for every generation.
The document view covers the selected asset, not necessarily every imported
module or every part of the rendered page; see
[MDX preview and document review](038-mdx-document-review.md).

Document grouping permits selected units only within the same asset, actual
extraction, available source revision, branch, target locale, and compatible
source-rule/plural-guidance bucket. Existing screenshot context remains useful
when available. Keep distinct screenshot groups separate
so a request cannot attach one group's image to unrelated selected passages.
These boundaries may split a document into several generations even when it
fits the size limit. A screenshot marker groups eligible selected units; it
does not authorize translating every unit shown in the screenshot. Code alone
does not establish how often integrations provide screenshots.

## Position-aware context selection

Select context after establishing document occurrences. The document order is
an input to the algorithm, not something inferred from the IDs being translated.
The following alternatives have different consequences:

| Strategy | Strength | Failure to avoid |
| --- | --- | --- |
| One contiguous window | Preserves uninterrupted discourse around a single selection | A long adjacent block can consume the budget. Spanning several distant selections can pull in a large irrelevant middle. Always identify missing boundaries. |
| Distance-balanced neighborhoods | Gives each requested passage nearby source/target context and avoids a document-prefix bias | Alternating units can create gaps and lose the section topic. Rank by occurrence distance, share budget fairly across selected regions, and transmit retained units in original order. |
| Containing headings plus local neighborhoods | Retains section/topic information while covering immediate neighbors | A catalog or unsupported format may have no trustworthy headings. Metadata needs a verified hierarchy; arbitrary short strings must not be promoted to headings. |

Complete bilingual context is included when the asset fits the request budget,
regardless of file format or whether its reading order is known. Otherwise all
selected units are reserved first and optional context is selected from the
available location evidence:

- For verified template or explicit asset order, try immediate preceding and
  following units for each selection, then an available containing-heading cue,
  then expand by increasing unit distance. Preserve the actual positions in the
  payload. Generic explicit order does not manufacture heading structure.
- For source usages, first try all units sharing the selected occurrences' file
  scopes. A complete relevant file can fit even when the whole catalog does not.
  If those scopes exceed the budget, expand only around positioned selected
  occurrences using line/column order within each file. A unit with repeated
  occurrences can draw context from each relevant file; its source/target payload
  remains deduplicated. Unrelated catalog files do not fill the remaining budget.
- Without reliable positions, a scope too large to include completely supplies
  selected units only, with unknown order and explicit partial coverage.

A distant pair of selections gets separate local expansion rather than a forced
span between them. Shared candidates are deduplicated. Selection order breaks
budget ties; there is no equal byte quota per selected region. A reference unit
that cannot fit is skipped without terminating other candidates. Expansion can
continue beyond an omitted unit, but original positions and coverage metadata
must not imply adjacency across that gap. Unit text is never silently truncated.

For MDX, distance is between translatable units; opaque block gaps stay visible
in the parsed ordinals. Paragraphs use the nearest preceding heading as a topic
cue; a selected heading uses a preceding shallower heading. This is one cue,
not a computed hierarchy of every heading ancestor, and expansion can cross
section boundaries. Usage paths establish source-file boundaries, not component
or rendered-screen boundaries. More precise section/component metadata remains
a possible refinement rather than an assumption in the current heuristic.

Position and budget examples for implementation tests:

- Inserting a new unit between existing paragraphs places it between their
  current occurrences, regardless of its newer ID; their targets remain context.
- Reordering two unchanged blocks updates their positions without changing their
  IDs or translations. A cached extraction order from the prior source is stale.
- A long earlier unit must not consume a prefix budget before a selected passage
  near the document's end receives its local context.
- For several selected passages, nearby selections share context; distant ones
  get balanced neighborhoods. If selected content itself exceeds the limit,
  partition the work and report partial coverage in each request.
- The same unit used twice in one file, or in two files, has multiple occurrences.
  Context must identify which occurrences are represented instead of selecting
  one arbitrary usage from a set or pretending the two files are consecutive.
- Missing positions do not exclude a small asset's complete bilingual context.
  For a large asset they yield selected-only context with unknown order and
  explicit partial coverage. A large catalog of unrelated application strings
  must not be called a page merely because every string has the same asset ID.
- A virtual asset can have no raw template, content hash, branch, or positions
  and still provide aligned current translations. Adding or changing explicit
  positions must change context order without changing translation identity.

### Sending the complete catalog instead

Sending every source/target pair once can be technically feasible when the
complete request fits the chosen model's usable input window. It avoids
heuristic context omission and gives a useful alternative to benchmark against
local windows. It still requires an explicit selected-ID list and selection-only
output/import; more context does not authorize more writes.

Evaluate feasibility with actual token counts for the exact model and complete
serialized request, including system instructions, locale rules, glossaries,
source descriptions, target text, and applicable image costs. Reserve enough
space for the selected translations and provider-specific reasoning/output
limits. Account for latency and cost as measured properties, not assumptions.
A character estimate or a count of catalog entries cannot establish that the
request fits. The 32,768-byte bound below is deliberately a simpler
application limit; it does not implement model-aware full-catalog admission.

Even when it fits, a catalog may combine unrelated screens or files and have no
document reading order. Label that payload as catalog reference, retaining
credible file/occurrence metadata where available, rather than claiming one
coherent document. Current source alone cannot establish adoption, provider
usage, or a quality advantage for either full-catalog or local-window context.
Compare both on representative synthetic/public tasks and measure terminology,
reference resolution, source fidelity, cost, latency, and preservation of human
edits before adopting model-aware full-catalog admission. Small generic catalogs
already use complete bilingual context within the application bound; that does
not establish the quality of much larger full-catalog requests.

## Size and coverage limits

The application limit is 32,768 UTF-8 bytes for the serialized input JSON
and at most 64 selected units per generation. Count serialized content, including
escaping, metadata, and target translations, rather than applying an estimated
character limit independently to every source. This is a deterministic input
size bound, not a tokenizer measurement or a guarantee about every provider's
complete prompt and output window. The surrounding instructions, image inputs,
and output allowance still have separate costs and limits. Optional integrity
repair retains the bounded document JSON but appends candidate/error data
separately; the limit is not a cap on the complete repair request.

Keep complete selected units. Partition an oversized selection into bounded
requests; fail an individually oversized selected unit explicitly rather than
silently truncating its source, target, or instructions. Apply the selection
policy above to the remaining budget and restore original order wherever that
order is established. Preserve verified structure metadata and file occurrences
on retained units; deterministic ordering of unknown-position rows is not reading
order.
Prepare every request for a locale before submitting any provider work, so an
oversized selected unit in a later group cannot abandon earlier in-flight
requests. Such a preparation failure aborts that locale explicitly; it does not
silently discard the offending unit or fall back to an unbounded document request.

When known context is omitted, mark coverage as partial and include unit counts
through `totalUnitCount` and `omittedUnitCount`. Unknown order is separate from
missing context: all unordered units can still be complete. An unavailable shared
snapshot instead uses unavailable coverage and unknown counts (`-1`), never a
claim that selected-only input is the entire asset. Keep original positions and
occurrences so gaps and file boundaries remain visible. Do not call a
bounded neighborhood the full document, and do not fill the budget with an
arbitrary sorted prefix that can exclude the selected passage's neighbors.
Requests split by rules, screenshots, or size do not share generated targets
automatically; each uses the existing translation snapshot as context.

## Neighbor effects without broader writes

A changed sentence can make a neighboring pronoun, grammatical agreement, or
terminology choice inconsistent. Shared context helps the selected translation
fit its neighbors, but cannot guarantee all existing neighbors remain correct.
This change adds no mandatory second review pass and does not silently expand
the selected write scope.

One follow-up is a bounded `contextIssues` result containing an unselected
context unit ID and an explanation without a replacement target. Another is a
separate proposal channel in the same generation:

```json
{
  "translations": [{"id": 102, "target": "Nouvelle phrase."}],
  "dependentEdits": [{
    "id": 103,
    "target": "Phrase voisine proposée.",
    "causedBy": [102],
    "reason": "Agreement with the changed preceding sentence."
  }]
}
```

This is an alternative response contract, not the implemented `targets` schema.
Validate ordinary translations against the exact selection, dependent IDs
against unselected context actually supplied, and `causedBy` against selected
IDs. Keep proposed dependent edits separate from the ordinary importer and show
their existing values, reasons, and source/target snapshot in a review surface.
Whether to offer explicit application there or require a later translation or
review action remains a product decision. Never silently apply these proposals
or infer permission from the model's explanation. Both alternatives can use one
generation; neither requires a mandatory second model pass. The initial code
does not detect, persist, or display neighboring issues or dependent edits.

## Evidence behind the design

- [DeepL's text API](https://developers.deepl.com/api-reference/translate/request-translation)
  says array items translate independently; merely sending several texts in one
  request does not make them shared context. Its separate context parameter
  influences translation without itself being translated.
- [DeepL's context guide](https://developers.deepl.com/docs/learning-how-tos/examples-and-guides/how-to-use-context-parameter)
  recommends surrounding content for ambiguity, grammatical clues, and names.
  It documents a 128 KiB total request bound and says document translation uses
  broader context. These contracts do not reveal internal model-call counts.
- [Phrase continuous projects](https://support.phrase.com/hc/en-us/articles/5709703661468-Continuous-Projects-TMS)
  carry unchanged segments and their target translations into updated files.
  [Crowdin's changed-string options](https://support.crowdin.com/developer/configuration-file/)
  distinguish retaining a changed source's translation from retaining its
  approval. Both support keeping selection, alignment, and review state separate.
- [Weblate's translation workflows](https://docs.weblate.org/en/latest/workflows.html)
  describe filling empty translations without replacing existing human work and
  recording AI evaluation findings without editing or approving translations.
  Its [LLM context documentation](https://docs.weblate.org/en/latest/admin/machine.html#llm-translation-context)
  also describes using existing translations as examples while preserving markup
  and placeholders.
- [Google document translation](https://docs.cloud.google.com/translate/docs/advanced/translate-documents)
  and [Azure document translation](https://learn.microsoft.com/en-us/azure/ai-services/translator/document-translation/overview)
  expose format-preserving document workflows. Their overviews do not establish
  one model invocation per document or selective preservation of human edits.
- [Voita et al., ACL 2019](https://aclanthology.org/P19-1116/) identify deixis,
  ellipsis, and lexical cohesion as context-sensitive errors that ordinary
  sentence metrics can miss. [Herold and Ney, 2023](https://arxiv.org/abs/2306.05183)
  study tradeoffs between local and longer context in their NMT architectures.
  This motivates relevant context and targeted evaluation; it does not prove
  that longer context always hurts current language models.

## Validation

Use synthetic fixtures for an initially untranslated document, a small addition
among human-edited translations, and a changed source with an old target and
verified previous source. Check source/target alignment, true order when known,
explicit unknown ordering, exact response membership, and preservation of all
unselected values. Cover virtual assets without templates or branches, generic
extracted catalogs, multiple assets/extractions/branches, incompatible prompt buckets, screenshot
boundaries, duplicate IDs, reordered output, and missing or extra outputs.

Exercise the byte limit with escaping and multibyte text, selection splitting,
an oversized single unit, and a late-document selection whose nearest neighbors
must survive ahead of distant prefix context. Assert coverage metadata after
truncation and the absence of repeated per-unit document context. Mocked provider
tests establish request/import behavior, not linguistic improvement. A separate
quality evaluation should first establish a full bilingual document baseline,
then compare local windows and alternative representations with equal settings
on representative public or synthetic documents. Measure ambiguity, reference
resolution, terminology, preservation of meaning and human edits, along with
latency, token use, and cost. Passing membership and size checks does not settle
the quality tradeoff.
