package com.box.l10n.mojito.mf2;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Parses and formats messages from one immutable catalog. Each runtime owns
 * its own bounded LRU, shared across all locales in the snapshot.
 */
public final class Mf2CatalogRuntime {
    private static final Mf2FunctionRegistry DEFAULT_FUNCTIONS = Mf2FunctionRegistry.defaults();
    private final Mf2PackedCatalog catalog;
    private final int capacity;
    private final LinkedHashMap<Long, Mf2Message> cache = new LinkedHashMap<>(16, 0.75f, true);

    /** Retain up to 1,024 recently parsed messages. */
    public Mf2CatalogRuntime(Mf2PackedCatalog catalog) {
        this(catalog, 1024);
    }

    /** A capacity of zero disables caching. */
    public Mf2CatalogRuntime(Mf2PackedCatalog catalog, int cacheCapacity) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        if (cacheCapacity < 0) throw new IllegalArgumentException("Negative cache capacity");
        capacity = cacheCapacity;
    }

    /** Equal sources can share a model across IDs and locales. Missing keys return null. */
    public Mf2Message message(String locale, String id) throws Mf2Exception {
        long cell = catalog.cell(locale, id);
        if (cell == 0) return null;
        if (capacity == 0) return parse(cell);
        synchronized (cache) {
            Mf2Message hit = cache.get(cell);
            if (hit != null) return hit;
        }

        // Keep page reads, UTF-8 decoding and parsing outside the lock.
        Mf2Message parsed = parse(cell);
        synchronized (cache) {
            Mf2Message existing = cache.putIfAbsent(cell, parsed);
            if (cache.size() > capacity) cache.pollFirstEntry();
            return existing == null ? parsed : existing;
        }
    }

    private Mf2Message parse(long cell) throws Mf2Exception {
        Mf2ParseResult result = Mf2Parser.parseToModel(catalog.source(cell));
        if (result.hasDiagnostics()) {
            Mf2ParseDiagnostic first = result.diagnostics().getFirst();
            throw new Mf2Exception(first.code(), first.message());
        }
        return result.model();
    }

    public Mf2FormatResult format(String locale, String id, Map<String, ?> arguments)
            throws Mf2Exception {
        Mf2Message message = message(locale, id);
        return message == null ? null : message.format(arguments, defaults(locale));
    }

    /** The options' locale selects both the source and the formatting rules. */
    public Mf2FormatResult format(String id, Map<String, ?> arguments, Mf2FormatOptions options)
            throws Mf2Exception {
        Mf2Message message = message(options.locale(), id);
        return message == null ? null : message.format(arguments, options);
    }

    public Mf2PartsResult formatToParts(String locale, String id, Map<String, ?> arguments)
            throws Mf2Exception {
        Mf2Message message = message(locale, id);
        return message == null ? null : message.formatToParts(arguments, defaults(locale));
    }

    public Mf2PartsResult formatToParts(String id, Map<String, ?> arguments, Mf2FormatOptions options)
            throws Mf2Exception {
        Mf2Message message = message(options.locale(), id);
        return message == null ? null : message.formatToParts(arguments, options);
    }

    private static Mf2FormatOptions defaults(String locale) {
        return Mf2FormatOptions.builder().locale(locale).functions(DEFAULT_FUNCTIONS).build();
    }
}
