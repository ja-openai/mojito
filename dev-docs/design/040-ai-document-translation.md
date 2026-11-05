# Document context for AI translation

## Intended behavior and implementation boundary

Translate the selected passages of a short page as part of one coherent document.
Supply the current source and available target text together, in document order,
so existing wording can guide terminology, references, and tone. On an initial
translation the selection can contain every unit. On later updates only selected
new or changed units are eligible for output and import; all other translations,
including human edits, remain reference material.

The implementation upgrades the existing `ASSET` context
mode only for online `TARGET_ONLY_DOCUMENT_V1` requests backed by a verified current
branch MDX source template. It loads that source blob, parses its structure, and
aligns current targets to its extracted units. The broader alternatives below
are design options, not implemented behavior. Generic catalog support requires
credible occurrence metadata;
it should not be implied by an asset ID alone. Selecting `TARGET_ONLY_NEW` restores the
original translation prompt and text-unit JSON, including source-only asset context. Deployment
configuration and local implementation are separate states.
See [AI translation quality](032-ai-translation-quality.md) for the existing
generation, validation, repair, and import contracts.

### Prompt and input format names

Use a descriptive family and an explicit version for a new prompt, such as
`TARGET_ONLY_DOCUMENT_V1`. After release, give changes to its instructions a new ID such as
`TARGET_ONLY_DOCUMENT_V2`. Keep each version selectable as a translation mode.
Queued jobs retain their selected version.
`TARGET_ONLY_NEW` is the historical API name for the original text-unit prompt.

Keep the completion input names consistent with the existing input/output records.
`CompletionMultiTextUnitInput` contains the flat text-unit list; `CompletionDocumentInput`
contains the shared document layout. A prompt revision can reuse either format.

## One aligned document, one explicit selection

Use an ordered list of aligned units and a separate list of selected IDs, rather
than a list of selected source strings accompanied by two opaque full-document
strings. Separate source and target strings become difficult to align when a
translation is missing, source text has changed, or repeated text occurs in the
document. An aligned list makes those cases explicit and lets the importer check
membership without reconstructing alignment from model output.

The request contract below uses synthetic content. `position` is the current
parsed block ordinal, so skipped opaque blocks can leave gaps. `complete` means
all aligned translatable units of this asset are present, not all raw template
content or recursively imported modules:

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
        "existingTarget": {"content": "Préparer votre visite", "hasBrokenPlaceholders": false},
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
        "existingTarget": {"content": "L’entrée est gratuite pour les enfants.", "hasBrokenPlaceholders": false},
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
is a separate concern from source/target alignment. The MDX provider obtains
`previousSource` through the current variant's persisted leveraging relationship.
A different prior source marks the pair stale. Without that provenance, targets
excluded from localized output, missing status, or marked translation needed
are unknown; a missing target is missing. These reference states do not replace
the ordinary importer's integrity checks. Reference targets carry the persisted
exclusion flag. Detailed integrity errors are loaded only for selected units.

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
documents `.md` as an accepted Responses API input and text extraction for
non-PDF text/document files. Direct `input_file` is distinct from `file_search`,
which retrieves from chunked files. File content still consumes model context;
uploading it does not establish better quality, unchanged extraction, or a
single internal translation call. Any file variant must verify extracted
content, anchors, and source revision. The current implementation uploads no
document file and uses no retrieval tool.

## Context provenance and request grouping

Prefer extracted units for source/target alignment and translation identity.
Treat source identity and source order as different data. A stable unit ID can
retain its translation while moving to another position. An insertion in the
middle must not appear at the end merely because it has the newest database ID.
Neither database ID order nor lexical key order proves reading order.

The preexisting generic `ASSET` provider sorts by name and then ID and keeps an estimated
10,000-character prefix. Its `USAGES` mode sorts by usage line, falling back to
asset-text-unit ID where a line is absent. The shared limiter stops at the first
unit that would exceed the budget. Neither path selects context by distance to
the requested unit; a long earlier unit can hide every useful later neighbor.
This existing behavior should not become the document-order contract.

| Ordering source | What it establishes | Lifecycle and limits |
| --- | --- | --- |
| Current source template | The supported parser's current block order, type, depth, and line positions | Require the template for the exact asset, branch, and source revision and match parsed identities/content to the selected extraction. Reparse after insertions or reordering, including reorder-only updates. A missing, stale, unsupported, or mismatched template does not establish order. |
| Persisted extraction ordinal | Explicit per-occurrence order without parsing at generation time | A possible broader design, not a field currently exposed by `AssetTextUnit`. It must be written for every extraction occurrence, scoped to the source revision/branch, and refreshed when unchanged units move. Store it separately from translation identity; an ordinal on a deduplicated global unit is insufficient. |
| Source usages | A path and optional line/column for an occurrence | `AssetTextUnit` currently stores a set of usage strings, updated during extraction. Validate that positions describe the same current source snapshot; use path, line, and column together. A catalog can reference several source files, and one unit can have several occurrences. A set is not reading order, and a path without positions is not a neighbor signal. |

For an MDX asset with a matching source template, `MdxDocument.blocks()` supplies
parser order and block metadata without evaluating JavaScript. This is a
concrete first-stage source of structure. Generic usage support should follow
only after its revision, branch, and occurrence semantics are established.
Repeated appearances need occurrence positions in the context representation
even if they share one translation ID; output still contains that selected
translation ID only once. Do not merge separate files into a fabricated document
by sorting their paths. If different occurrences require different wording, that
is an identity/modeling issue that grouping cannot resolve.

The implemented MDX provider resolves the current branch extraction independently
of the search DTO's merged extraction. A short repeatable-read metadata transaction
checks row/payload bounds and reads aligned current targets; blob loading follows
outside that transaction. The blob hash must match the source revision, and every
translatable parsed block must match exactly one extraction row by identity and
source content. The anchor's ID/source must also match. This establishes one
source revision, not a lock against later source or target changes during model
generation. The provider caps loading at 2,000 rows/parsed blocks and 256,000
characters, including a metadata preflight for aligned text payloads. The AI context
service throws when an MDX template exceeds this character limit, before parsing.
Blob storage has no document-processing size limit.

An unavailable, unsupported, mismatched, or over-budget row snapshot falls back to
the preexisting context path. It does not produce a document payload or claim
document coverage. This conservative fallback is a first-stage limitation,
especially for very large MDX assets; a later provider could load bounded
occurrences without first materializing the complete source/template.

When credible positions are unavailable, use selected units only and explicitly
report unknown order and unavailable document context in a future general
document mode. This is a proposed fallback contract, not a change to the
existing generic `ASSET` or `USAGES` paths in the MDX-only first stage. Stable
sorting can make
that selected-only payload reproducible; it must not justify adding a lexical
prefix of an unrelated catalog. A future unordered terminology retrieval mode
could be useful, but would need a separate contract from document neighbors.

Raw source can preserve useful headings, markup, and nontranslatable structure,
but can also contain code and unrelated metadata. Use it to recover structure
where the supported parser can align it to the exact extraction. Do not assume
a localized raw asset is already stored: the ordinary localization/export path
generates it from a template and current translations. Building the request from
aligned units avoids requiring a full pull/export operation for every generation.
The document view covers the selected asset, not necessarily every imported
module or every part of the rendered page; see
[MDX preview and document review](038-mdx-document-review.md).

Document grouping permits selected units only within the same asset, current
source revision, branch, target locale, and compatible source-rule/plural-guidance
bucket. Existing screenshot
context remains useful when available. Keep distinct screenshot groups separate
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

The implemented first-stage policy includes complete context for a small verified
MDX asset. Otherwise it reserves all selected units, tries the immediately
preceding/following translatable unit for each selection, then the nearest
preceding heading, then expands by increasing translatable-unit distance on both
sides. Candidates shared by selections are deduplicated. A distant pair of
selections gets separate local expansion rather than a forced span between them.
Selection order breaks budget ties; there is no equal byte quota per selection.
This approximates balanced neighborhoods while keeping the policy deterministic.

A reference unit that cannot fit is skipped without terminating other candidates.
The algorithm can continue beyond that omitted unit; original block positions
make that gap visible. It never sends truncated unit text. Distance is measured
between translatable units; opaque block gaps are reflected in the transmitted
positions rather than treated as additional candidate units. Paragraphs use the
nearest preceding heading as a simple topic cue. A selected heading uses the
nearest preceding shallower heading instead of a peer section. This is one cue,
not a computed hierarchy of all containing heading ancestors; local expansion
can still cross section boundaries. More explicit section-aware windows remain
a possible refinement.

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
- Missing positions yield selected-only context with an explicit unavailable
  ordering state in the proposed general document mode. The MDX-only stage
  leaves existing generic behavior separate. A large catalog of unrelated
  application strings must not be called a page, even if every string has the
  same asset ID.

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
request fits. The 32,768-byte first-stage bound below is deliberately a simpler
application limit; it does not implement model-aware full-catalog admission.

Even when it fits, a catalog may combine unrelated screens or files and have no
document reading order. Label that payload as catalog reference, retaining
credible file/occurrence metadata where available, rather than claiming one
coherent document. Current source alone cannot establish adoption, provider
usage, or a quality advantage for either full-catalog or local-window context.
Compare both on representative synthetic/public tasks and measure terminology,
reference resolution, source fidelity, cost, latency, and preservation of human
edits before choosing a broader default. This remains a follow-up alternative;
the MDX-only integration does not change generic catalog behavior.

## Size and coverage limits

The application limit is 32,768 UTF-8 bytes for the serialized input JSON
and at most 64 selected units per generation. Count serialized content, including
escaping, metadata, and target translations, rather than applying an estimated
character limit independently to every source. This is a deterministic input
size bound, not a tokenizer measurement or a guarantee about every provider's
complete prompt and output window. The surrounding instructions, image inputs,
and output allowance still have separate costs and limits. Optional integrity repair retains the
bounded document JSON but appends candidate/error data separately; the limit is not a cap on the
complete repair request.

Keep complete selected units. Partition an oversized selection into bounded
requests; fail an individually oversized selected unit explicitly rather than
silently truncating its source, target, or instructions. Apply the selection
policy above to the remaining budget and restore original order in the
transmitted list. Preserve verified structure metadata on retained units.
Submit each request as it is built, using the existing client pool to limit
concurrency. If preparation fails for a later group, wait for already submitted
requests to finish, then abort that locale without importing translations. Keep
the original preparation error; do not silently discard the offending unit or
fall back to an unbounded document request.

When known context is omitted, mark coverage as partial and include total/included
unit information through `totalUnitCount` and `omittedUnitCount`. A future generic
document mode needs a distinct unavailable-context state when ordering is unknown,
not a claim of complete selected-only document coverage. The MDX provider currently
falls back to the preexisting context path in that situation.
Keep original positions so gaps remain visible. Do not call a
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
unselected values. Cover multiple assets/extractions/branches, incompatible
prompt buckets, screenshot boundaries, duplicate IDs, reordered output, and
missing or extra outputs.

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
