# JavaScript MF2 Core

Zero-dependency ESM package for Mojito's native JavaScript MessageFormat 2 core.

This package mirrors the Rust/Java package boundaries:

- `parser.js`: MF2 source to the Unicode MF2 Interchange Data Model
- `formatter.js`: parser-free formatting from the model
- `formatMessageToParts`: first-class structured output for React/HTML/native UI
  renderers
- `tools/conformance.js`: shared fixture runner outside the published package
  files

Package modules and `.d.ts` files live under `src`. Conformance, Unicode test,
benchmark, package-boundary, and demo entry points live under `tools`, `tests`,
and `examples`; `package.json` publishes only the package files via `files`.

The package root exports the stable app-facing parser/formatter API:

- `parseToModel`
- `formatMessage`
- `formatMessageToParts`
- `FunctionRegistry`
- `MF2Error`

`formatMessage` returns `{ value, errors, ok, hasErrors }`.
`formatMessageToParts` returns `{ parts, errors, ok, hasErrors }`.
By default, formatting recovers with Unicode MF2 visible fallback values such
as `{$name}` while preserving diagnostics in `errors`. Applications can pass
`onMissingArgument` and `onFormatError` callbacks to replace the local fallback
value while still collecting the diagnostic.

`FunctionRegistry.defaults()` is the normal JavaScript app registry and
currently matches `FunctionRegistry.portable()`: dependency-free handlers for
`:string`, `:offset`, unlocalized numeric formatting for `:number`, `:integer`,
and `:percent`, plus numeric selectors and CLDR plural matching. Unsupported
functions recover with visible MF2 fallback output and collected diagnostics.

Browser-sensitive consumers can use explicit subpath imports:

- `@mojito-mf2/core/parser`: parser only
- `@mojito-mf2/core/formatter`: formatter only, no parser import
- `@mojito-mf2/core/packed`: immutable resource bundle reader and MF2 runtime
- `@mojito-mf2/core/portable`: dependency-free portable registry factory
- `@mojito-mf2/core/intl`: `Intl`-backed registry factory for locale-pretty
  number, percent, integer, currency, date, time, datetime, and relative time

The root import remains the stable compatibility API. Locale lookup,
CLDR plural-rule helpers, `partsToString`, `selectPluralCategory`, and
`valueToString` are formatter internals rather than public root exports,
matching the Java package-private helper boundary.

Use the `Intl` registry explicitly when browser or Node platform formatting is
wanted:

```js
import { FunctionRegistry, formatMessage, parseToModel } from "@mojito-mf2/core";
import { createIntlFunctionRegistry } from "@mojito-mf2/core/intl";

const model = parseToModel("Due {$delta :relativeTime unit=day}").model;
const functions = createIntlFunctionRegistry(FunctionRegistry);
const result = formatMessage(model, { delta: -1 }, { locale: "fr", functions });
```

The Intl number adapter supports `notation=standard|scientific|engineering|compact`,
the website's legacy `:number style=percent`, integer padding, and significant
digits. Integer/significant digit sizes are 1–21; fraction digit sizes are 0–100.
Direct options override inherited numeric options, subject to numeric type
boundaries; `:percent`, `:currency`, and `:integer` keep their fixed styles.

Nonstandard notation, significant-digit options, and legacy number percent style
currently support **formatting only**. A numeric selector using these effective
options reports `bad-option` and `bad-selector` and chooses the fallback. Standard
notation, fraction-digit options, and the standard `:percent` function retain the
existing selection support. Custom formatter/selector overrides take ownership of
the replaced function's selection policy.

The Intl date/time adapter uses `dateStyle`, `timeStyle`, and `timeZone` as the
canonical option names. Legacy `length`, `precision`, `dateLength`,
`timePrecision`, and shared `style` aliases are accepted for parity with the
other runtimes.

Each Intl registry keeps at most 64 recently used host formatter configurations.
This avoids repeatedly constructing `Intl.NumberFormat`, `Intl.DateTimeFormat`
and `Intl.RelativeTimeFormat` for the same locale and options. The cache contains
no catalog models, argument objects, or formatted results and is released with
the registry (copies made with `withFunction` share its bounded cache). Set
`formatterCacheSize` to an integer from 0 to 1024 when creating the registry to
choose another bound; 0 disables caching. Variable option values are resolved on
every call before lookup, and failed formatter constructions are never cached.

Numeric operands for `:number`, `:integer`, and `:percent` are limited to
JavaScript's safe integer range. Integral strings and `BigInt` values outside
that range are rejected with an MF2 diagnostic instead of being silently
rounded; this package does not promise arbitrary-precision numeric formatting.
`:offset` still formats large decimal strings and `BigInt` values exactly, but
ordinary numeric/category selection for those values is rejected. An
`:offset select=exact` declaration can safely match the exact formatted result
without numeric coercion. Unsafe host `number` values are always rejected
because their original integer value has already been lost.

Both the portable and Intl registries cap `minimumFractionDigits` and
`maximumFractionDigits` at 100. Larger values are rejected as bad options
before allocation or delegation to a host formatter.

TypeScript uses the same JavaScript package. The public `.d.ts` files
live beside the ESM modules and are exposed through the package root `types`
condition. This keeps TypeScript as a typed consumer surface for
`@mojito-mf2/core`, not a separate implementation to keep in sync.

Plural selection uses generated CLDR cardinal/ordinal rules shared with the
other native runtimes.

Run:

```sh
npm run generate:plurals
npm run check
npm run check:types
npm run demo
npm run demo:intl
npm run bench:format
npm run bench:parse
npm run bench:plural
```

Function callback annotations and source records are detached read-only snapshots.
Edit the caller's catalog between format calls to change behavior; do not mutate
callback metadata. Numeric/source-option caches use weak, per-call ownership and
exclude variable-dependent histories. See `../spec/runtime-limits.md` for limits,
direction handling and the remaining application-level budgets.

## Packed resource bundles

```js
import { CatalogRuntime, openPackedCatalog } from "@mojito-mf2/core/packed";

const response = await fetch("/catalog.mf2rb");
const catalog = openPackedCatalog(new Uint8Array(await response.arrayBuffer()));
const source = catalog.source("en", "greeting"); // "Hello {$name}!"
const runtime = new CatalogRuntime(catalog);
runtime.format("en", "greeting", { name: "Ada" })?.value; // "Hello Ada!"
```

`openPackedCatalog(bytes)` and `new PackedCatalog(bytes)` both open a read-only
[MF2001](../conformance/packed/README.md) reader. It also accepts legacy
`RB001` catalogs and rejects unknown versions. The reader borrows the supplied
`Uint8Array` or Node `Buffer` directly and decodes only the indexes at open.
Keep the bytes immutable and open a new catalog for each update.

The reader's `source` returns the original pattern. Each `CatalogRuntime` parses
messages on demand. `message` returns the frozen model. `format` and `formatToParts`
use the requested locale and accept arguments and formatting options per call.
All four methods return `undefined` for a missing locale or ID. Parsing an
invalid pattern throws `MF2Error`.

Reuse a runtime to cache up to 1,024 parsed messages by payload range. Runtimes
sharing a reader have independent LRUs. Pass the capacity as the second argument
to `new CatalogRuntime(catalog, capacity)`. Zero disables caching.

## React integration

See [`@mojito-mf2/react`](../react/README.md) for `MF2Provider`, `<MF2>`, `useMF2`,
parsed catalog resources, and named markup renderers. Its `createMF2` and `useMF2`
APIs return an `MF2Runtime` with plain-text `format` and React `render` methods;
the core's `MF2Formatter` type describes a registry function callback. The React
runtime imports `@mojito-mf2/core/formatter` and `@mojito-mf2/core/intl`, without
importing the parser. `createIntlFunctionRegistry(FunctionRegistry,
{ timeZone: "UTC" })` sets a default for temporal functions; explicit and inherited
message timezone options still take precedence. Omitting this option preserves
the host timezone behavior.
