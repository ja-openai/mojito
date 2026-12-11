import { MF2Error } from "./errors.js";
import { formatMessage, formatMessageToParts } from "./formatter.js";
import { parseToModel } from "./parser.js";

// Keep payload ranges private to the reader and its runtimes.
const indexes = new WeakMap();

/** The caller owns the immutable byte view. No Node file APIs or full-buffer copy. */
export class PackedCatalog {
  constructor(bytes) {
    indexes.set(this, readIndex(bytes));
  }

  source(locale, id) {
    const index = indexes.get(this);
    const range = index.lookup(locale, id);
    return range === 0n ? undefined : index.decode(range);
  }
}

export function openPackedCatalog(bytes) {
  return new PackedCatalog(bytes);
}

function readIndex(bytes) {
  if (!(bytes instanceof Uint8Array)) throw new TypeError("Expected a Uint8Array");
  const data = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const u32 = (offset) => data.getUint32(offset, true);
  const utf8 = new TextDecoder("utf-8", { fatal: true, ignoreBOM: true });
  const string = (start, length) => utf8.decode(bytes.subarray(start, start + length));
  if (bytes.length < 20 || bytes.length >= 2 ** 31) throw new RangeError("Invalid packed catalog size");
  const magic = string(0, 8);
  if (magic !== "MF2001\0\0" && magic !== "RB001\0\0\0") {
    throw new RangeError("Invalid packed catalog header");
  }
  const table = 12 + u32(8);
  const keyCount = u32(12);
  const localeCount = u32(16);
  if (table < 20 + 4 * (keyCount + localeCount) ||
      keyCount * localeCount > (bytes.length - table) / 8) {
    throw new RangeError("Invalid packed catalog size");
  }
  const payload = table + 8 * keyCount * localeCount;
  let cursor = 20;
  function names(count) {
    const index = new Map();
    for (let i = 0; i < count; i++) {
      if (cursor + 4 > table) throw new RangeError("Missing catalog name");
      const length = u32(cursor);
      cursor += 4;
      if (cursor + length > table) throw new RangeError("Truncated catalog name");
      const name = string(cursor, length);
      if (index.has(name)) throw new RangeError("Duplicate catalog name");
      index.set(name, i);
      cursor += length;
    }
    return index;
  }
  const ids = names(keyCount);
  const locales = names(localeCount);
  if (cursor !== table) throw new RangeError("Trailing catalog metadata");

  return {
    lookup(locale, id) {
      const row = locales.get(locale);
      const column = ids.get(id);
      if (row === undefined || column === undefined) return 0n;
      // Keep both offset and length. An empty string may share the next value's offset.
      return data.getBigUint64(table + 8 * (row * keyCount + column), true);
    },
    decode(range) {
      const offset = Number(range & 0xffffffffn);
      const length = Number(range >> 32n);
      const start = payload + offset - 1;
      if (!offset || start + length > bytes.length) throw new RangeError("Invalid catalog range");
      return string(start, length);
    },
  };
}

function freezeModel(node) {
  if (node !== null && typeof node === "object") {
    for (const child of Object.values(node)) freezeModel(child);
    Object.freeze(node);
  }
}

/** Formats one catalog with an independent, bounded LRU of parsed messages. */
export class CatalogRuntime {
  #index;
  #capacity;
  #models = new Map();

  constructor(catalog, cacheCapacity = 1024) {
    this.#index = indexes.get(catalog);
    if (!this.#index) throw new TypeError("Expected a PackedCatalog");
    if (!Number.isSafeInteger(cacheCapacity) || cacheCapacity < 0) {
      throw new RangeError("Cache capacity must be a nonnegative safe integer");
    }
    this.#capacity = cacheCapacity;
  }

  message(locale, id) {
    const range = this.#index.lookup(locale, id);
    if (range === 0n) return undefined;
    const hit = this.#models.get(range);
    if (hit !== undefined) {
      this.#models.delete(range);
      this.#models.set(range, hit);
      return hit;
    }
    const { model, diagnostics } = parseToModel(this.#index.decode(range));
    if (model === null) {
      const error = diagnostics[0];
      throw new MF2Error(error.code, `${locale}/${id}: ${error.message}`);
    }
    freezeModel(model);
    if (this.#capacity > 0) {
      if (this.#models.size === this.#capacity) this.#models.delete(this.#models.keys().next().value);
      this.#models.set(range, model);
    }
    return model;
  }

  format(locale, id, args, options) {
    const model = this.message(locale, id);
    return model && formatMessage(model, args, { ...options, locale });
  }

  formatToParts(locale, id, args, options) {
    const model = this.message(locale, id);
    return model && formatMessageToParts(model, args, { ...options, locale });
  }
}
