import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { MF2Error } from "@mojito-mf2/core";
import { CatalogRuntime, openPackedCatalog, PackedCatalog } from "@mojito-mf2/core/packed";

const fixtures = new URL("../../conformance/packed/", import.meta.url);
const bytes = readFileSync(new URL("catalog.mf2rb", fixtures));

test("MF2001 and legacy RB001 require exact eight-byte headers", () => {
  const legacy = readFileSync(new URL("catalog.i18n", fixtures));
  assert.equal(bytes.toString("utf8", 0, 8), "MF2001\0\0");
  assert.equal(legacy.toString("utf8", 0, 8), "RB001\0\0\0");
  assert.equal(openPackedCatalog(legacy).source("fr", "save"), "Enregistrer");
  const future = Buffer.from(bytes);
  future.write("MF2002");
  for (const invalid of [future, bytes.with(6, 1), bytes.with(7, 1), legacy.with(5, 1)]) {
    assert.throws(() => openPackedCatalog(invalid), RangeError);
  }
});

test("a nonzero-offset view reads the exact shared catalog and preserves misses", () => {
  const padded = Buffer.concat([Buffer.alloc(3), bytes, Buffer.alloc(2)]);
  const catalog = openPackedCatalog(padded.subarray(3, 3 + bytes.length));
  const runtime = new CatalogRuntime(catalog);
  assert.equal(catalog.format, undefined);
  assert.equal(catalog.message, undefined);
  for (const locale of ["en", "fr"]) {
    const source = JSON.parse(readFileSync(new URL(`source/${locale}.json`, fixtures), "utf8"));
    for (const [id, pattern] of Object.entries(source)) assert.equal(catalog.source(locale, id), pattern);
  }
  assert.equal(runtime.format("en", "empty").value, "");
  assert.equal(runtime.format("fr", "共有").value, "𐐷 café 😀");
  for (const [locale, id] of [["en-US", "plain"], ["fr", "empty"], ["en", "cafe\u0301"], ["en", "missing"]]) {
    assert.equal(catalog.source(locale, id), undefined);
    assert.equal(runtime.message(locale, id), undefined);
    assert.equal(runtime.format(locale, id), undefined);
    assert.equal(runtime.formatToParts(locale, id), undefined);
  }
});

test("the LRU reuses ranges before decoding and applies each call's locale and arguments", (t) => {
  const catalog = new PackedCatalog(bytes);
  const runtime = new CatalogRuntime(catalog, 2);
  const fresh = new CatalogRuntime(catalog);
  const decode = t.mock.method(TextDecoder.prototype, "decode");
  assert.equal(runtime.format("en", "greeting", { name: "Ada" }).value, "Hello Ada!");
  assert.equal(runtime.format("en", "count", { n: 0 }).value, "other");
  assert.equal(runtime.format("fr", "count", { n: 0 }).value, "one");
  const parts = runtime.formatToParts("en", "same", { name: "Sam" }).parts;
  assert.equal(parts[1].value, "Sam");
  parts[1].value = "changed";
  assert.equal(runtime.format("en", "same", {}, { onMissingArgument: () => "you" }).value, "Hello you!");
  assert.equal(decode.mock.callCount(), 2);
  runtime.format("en", "plain"); // Evicts count. The alias refreshed greeting.
  assert.equal(runtime.format("en", "greeting", { name: "Lee" }).value, "Hello Lee!");
  assert.equal(decode.mock.callCount(), 3);
  runtime.format("en", "count", { n: 1 });
  assert.equal(decode.mock.callCount(), 4);
  fresh.format("en", "count", { n: 1 });
  assert.equal(decode.mock.callCount(), 5);
});

test("invalid patterns and capacity zero never populate the cache", (t) => {
  const catalog = openPackedCatalog(bytes);
  const runtime = new CatalogRuntime(catalog);
  const uncached = new CatalogRuntime(catalog, 0);
  for (const size of [-1, 0.5, "12", null, NaN, Infinity]) {
    assert.throws(() => new CatalogRuntime(catalog, size), RangeError);
  }
  assert.throws(() => new CatalogRuntime(bytes), TypeError);
  const decode = t.mock.method(TextDecoder.prototype, "decode");
  for (let i = 0; i < 2; i++) {
    assert.throws(() => runtime.format("en", "bad"), MF2Error);
    uncached.format("en", "plain");
  }
  assert.equal(decode.mock.callCount(), 4);
});

test("runtimes over the same reader own independent immutable messages", () => {
  const catalog = new PackedCatalog(bytes);
  const a = new CatalogRuntime(catalog, 1);
  const b = new CatalogRuntime(catalog);
  const off = new CatalogRuntime(catalog, 0);
  const original = a.message("en", "greeting");
  const other = b.message("en", "same");
  assert.equal(a.message("en", "same"), original);
  assert.notEqual(other, original);
  assert.notEqual(off.message("en", "same"), off.message("en", "same"));
  assert.throws(() => { original.pattern[1].arg.name = "changed"; }, TypeError);
  assert.throws(() => a.message("en", "bad"), { code: "unclosed-placeholder" });
  assert.equal(a.message("en", "greeting"), original);
  a.message("fr", "save");
  assert.notEqual(a.message("en", "greeting"), original);
  assert.equal(b.message("en", "greeting"), other);
});

test("equal ranges in different snapshots cannot share a message", () => {
  const updated = Buffer.from(bytes);
  updated.write("Edit", updated.indexOf("Save"));
  const first = new CatalogRuntime(openPackedCatalog(bytes));
  const second = new CatalogRuntime(openPackedCatalog(updated));
  assert.equal(first.format("en", "plain").value, "Save");
  assert.equal(second.format("en", "plain").value, "Edit");
  assert.equal(first.format("en", "plain").value, "Save");
});

// Two entries sharing an offset with different lengths. The text starts with U+FEFF.
const tiny = Uint8Array.of(
  ...Buffer.from("MF2001\0\0"), 24, 0, 0, 0, 2, 0, 0, 0, 1, 0, 0, 0,
  1, 0, 0, 0, 65, 1, 0, 0, 0, 66, 2, 0, 0, 0, 101, 110,
  1, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 4, 0, 0, 0,
  0xef, 0xbb, 0xbf, 120,
);

test("an empty string can share the next string's offset", () => {
  const runtime = new CatalogRuntime(openPackedCatalog(tiny));
  assert.equal(runtime.format("en", "A").value, "");
  assert.equal(runtime.format("en", "B").value, "\ufeffx");
});

test("zero keys or zero locales describe an empty catalog", () => {
  const noKeys = Uint8Array.of(
    ...Buffer.from("MF2001\0\0"), 14, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0, 101, 110,
  );
  const noLocales = tiny.slice(0, 30).with(8, 18).with(16, 0);
  for (const input of [noKeys, noLocales]) {
    assert.equal(new CatalogRuntime(openPackedCatalog(input)).format("en", "A"), undefined);
  }
});

test("reject invalid header, metadata, counts and table at open", () => {
  for (const input of [
    tiny.subarray(0, 12), tiny.with(0, 0), tiny.with(8, 25), tiny.with(15, 255),
    tiny.with(20, 100), tiny.with(29, 65), tiny.with(24, 255), tiny.subarray(0, 51),
  ]) assert.throws(() => openPackedCatalog(input));
});

test("bad ranges and invalid UTF-8 fail only when accessed", () => {
  for (const input of [tiny.with(44, 0), tiny.with(47, 255), tiny.with(48, 5), tiny.with(55, 255)]) {
    const catalog = openPackedCatalog(input);
    const runtime = new CatalogRuntime(catalog);
    assert.equal(catalog.source("en", "A"), "");
    assert.throws(() => catalog.source("en", "B"));
    assert.throws(() => runtime.format("en", "B"));
  }
});
