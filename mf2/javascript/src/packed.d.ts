import type {
  MF2Arguments,
  MF2FormatOptions,
  MF2FormatResult,
  MF2Message,
  MF2PartsResult,
} from "./types.d.ts";

/** Borrows an MF2001 or legacy RB001 view. Keep its backing buffer immutable while in use. */
export class PackedCatalog {
  #private;
  constructor(bytes: Uint8Array);
  source(locale: string, id: string): string | undefined;
}

export function openPackedCatalog(bytes: Uint8Array): PackedCatalog;

export class CatalogRuntime {
  #private;
  /** The default capacity is 1024. Set it to zero to disable caching. */
  constructor(catalog: PackedCatalog, cacheCapacity?: number);
  /** The returned message and its descendants are frozen. */
  message(locale: string, id: string): MF2Message | undefined;
  format(
    locale: string,
    id: string,
    args?: MF2Arguments,
    options?: Omit<MF2FormatOptions, "locale">,
  ): MF2FormatResult | undefined;
  formatToParts(
    locale: string,
    id: string,
    args?: MF2Arguments,
    options?: Omit<MF2FormatOptions, "locale">,
  ): MF2PartsResult | undefined;
}
