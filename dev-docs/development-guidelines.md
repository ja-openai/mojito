# Development guidelines

## Prerequisites and commit scope

Before starting a feature, identify the changes it needs to the existing code. Extract behavior-preserving refactors and independently useful bug fixes into small commits ahead of the feature, in dependency order. Revisit the split when implementation uncovers another prerequisite. Each commit should build and be reviewable and testable on its own. Keep a regression test with the fix it verifies, and keep changes together when they must land together for the application to work.

For example, if a bulk action needs the existing Workbench search filters, extract the filter conversion first and verify the existing search returns the same rows. The next commit can then show exactly what the bulk action adds.

## Application-wide configuration

Reserve changes to `Application.java` and other shared startup or configuration classes for major changes that apply across Mojito. Keep feature-specific request types, validation, and serialization in the feature package. The application bootstrap should be able to start without referring to any of those types.

Use Spring and Jackson the way comparable Mojito features already use them. Put a business rule in the endpoint or service that owns it. If the existing framework behavior itself needs to change, show the maintainer how it works today, which callers would change, and how they would migrate. Get maintainer review of that proposal and land the infrastructure work in its own commit before a feature depends on it.

## Java dependency names

Name injected fields and their constructor parameters after the full Java type name in lower camel case. For example, use `assetTextUnitToTMTextUnitRepository` for a dependency of type `AssetTextUnitToTMTextUnitRepository`. Use the same convention for test dependencies.

## API and service boundaries

Before adding an endpoint or request field, trace the calling client and show what it cannot do with the existing API. For example, Workbench already selects source rows by passing the repository's source locale in `localeTags`. A bulk action should reuse that search. Keep a necessary wire change with its callers, update each affected typed client, and test the request the client sends.

Use typed records for structured requests and responses with a known shape. Name them for the feature and operation, such as `SourceChangeSaveResult` for `save`. Reuse the bundle type when export and submission carry the same editable document. Each web service owns its wire types and maps them to service inputs and results. The REST client owns its corresponding types.

Validate requests at the web-service boundary. Enforce a model’s document-size budget when preparing its input so other consumers can read the complete stored asset.

## Queries and writes

Check the deployed behavior and the closest existing API. Reproduce a data issue through the supported write path, and build fixtures that respect the schema and the extractor’s text-unit identity rules. A search can return one row per matching locale. Apply the requested locale, target, and status filters before collecting distinct source IDs.

Reuse values already loaded in a batch and write only changed rows. Use a repository method for a fixed lookup. For dynamic filters, reuse the existing searcher where it fits or build typed Criteria predicates with the generated entity metamodel. For example, `loadCurrent` fetches the requested translation pairs in one read. It groups text-unit IDs by locale and combines the groups with `OR`, so a unit requested in French cannot accidentally match a German translation. See [IncidentReviewBatchService](../webapp/src/main/java/com/box/l10n/mojito/service/agentreview/IncidentReviewBatchService.java).

Explain the need for a new persistence mechanism or a change to a shared table. Map each Mojito-owned table as a Hibernate entity. Hibernate creates the embedded HSQL tables from those mappings. Keep production DDL in Flyway migrations and put embedded seed rows in `db/hsql/data.sql`.

## Database locks

For a new feature with its own new table, choose concurrency control around the invariant that table owns. A short row lock can be appropriate when two workers must claim the same job exclusively. Keep the lock on the feature’s own rows and release it as soon as the claim is recorded.

When a feature leads you to propose changing an existing table's schema, indexes, constraints, write coordination, or locking behavior, ask the maintainer first. Name the tables and affected callers. A maintainer's explicit instruction to make a specific change is approval to proceed within that scope. This matters especially for repository and locale tables (including repository locales), the text-unit table families, and their audit tables. Locking a shared locale row can make unrelated repositories wait on each other. Locking a parent text unit can block translators working on different locales.

Prefer optimistic concurrency for ordinary edits. For stale edits, update only if the stored value or version still matches what the caller read. For duplicate inserts, use a unique constraint on the business key where appropriate. When proposing a blocking lock such as `SELECT … FOR UPDATE`, explain the race, why optimistic checks are insufficient, which rows it would lock, who else writes them, and how long the outer transaction would hold them.

For competing workers that should skip busy rows, put an explicit `FOR UPDATE SKIP LOCKED` in the claim query. The async job queue uses this to claim jobs. Incident assignment uses it in `claimAvailableByIds` on MySQL and PostgreSQL. Embedded HSQLDB lacks `SKIP LOCKED`, so incident tests there use the same ordinary read as preview. See [the queue claim SQL](../webapp/src/main/java/com/box/l10n/mojito/queue/AsyncJobQueueJdbcDialect.java) and [the incident repository](../webapp/src/main/java/com/box/l10n/mojito/service/badtranslation/TranslationIncidentRepository.java).

Test competing writers on the target engine in CI or a dedicated integration run. For a claim, hold one candidate row on the first connection. On a second connection, verify that the worker claims another candidate while the first lock is still held. See `manualSelectionAssignsAvailableIncidentWhileAnotherIsLocked` in [IncidentReviewManualBatchDbTest](../webapp/src/test/java/com/box/l10n/mojito/service/agentreview/IncidentReviewManualBatchDbTest.java). Evaluate lease updates and other coordination separately.

## Transactions and asynchronous work

Keep transactions short. Include the reads and writes that must agree. Check outer callers for transactions spanning remote calls, expensive processing, or job waits. Prefer eventual consistency where it fits.

Send notifications after the change commits. An after-commit listener can still run on the caller’s thread. Pass IDs or plain values to background workers so they can run after the Hibernate session closes. Check which request data stays in memory until validation, import, or repair finishes.

## Verification and review

Exercise the normal entry point and read back the result. Establish a comparable staging baseline before rollout. Use existing signals to measure success, failures, throughput, user-visible latency, and silent fallbacks. Time context loading separately from model calls when both contribute to latency.

When porting work, preserve the original author dates. Fold corrections into the owning unpublished commit and record its replacement revision. Track local verification, deployment, and observed behavior separately.
