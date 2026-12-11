package com.box.l10n.mojito.mf2;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

final class PackedCatalogTests {
    private static final Path FIXTURE = Path.of("../conformance/packed/catalog.mf2rb");

    private PackedCatalogTests() {}

    static void run() throws Exception {
        var catalog = Mf2PackedCatalog.open(FIXTURE);
        var runtime = new Mf2CatalogRuntime(catalog);
        check(catalog.source("en", "café").equals("☕"), "non-ASCII key");
        check(catalog.source("en", "cafe\u0301") == null, "exact key spelling");
        check(catalog.source("fr", "共有").equals("𐐷 café 😀"), "UTF-8 byte lengths");
        check(runtime.format("en", "empty", Map.of()).value().isEmpty(), "present empty message");
        check(runtime.format("fr", "empty", Map.of()) == null, "no implicit fallback");
        check(catalog.source("EN", "plain") == null, "exact locale");
        check(runtime.format("", "plain", Map.of()) == null, "unknown locale before option creation");
        check(runtime.formatToParts("en", "missing", Map.of()) == null, "unknown ID");
        check(catalog.source("en", "bad").equals("Hello {"), "lazy parsing");
        check(runtime.format("en", "greeting", Map.of("name", "A")).value().equals("Hello A!"), "format");
        var parts = runtime.formatToParts("en", "same", Map.of("name", "B"));
        check(parts.ok() && parts.parts().get(1) instanceof Mf2FormattedPart.Expression e
                && e.value().equals("B"), "fresh arguments on a cache hit");
        var options = Mf2FormatOptions.builder().locale("en").onMissingArgument(error -> "?").build();
        var recovered = runtime.format("greeting", Map.of(), options);
        check(recovered.hasErrors() && recovered.value().equals("Hello ?!"), "per-call recovery");
        check(runtime.message("en", "count") == runtime.message("fr", "count"), "shared range");
        check(runtime.format("en", "count", Map.of("n", 0)).value().equals("other"), "English plural");
        check(runtime.format("fr", "count", Map.of("n", 0)).value().equals("one"), "French plural");
        check(runtime.formatToParts("greeting", Map.of("name", "B"), options).equals(parts),
                "explicit options for parts");
        checkCache(catalog);
        checkConcurrentReaders(catalog);
        checkWriter();
        checkReplacement();
        checkInvalidData();
    }

    private static void checkCache(Mf2PackedCatalog catalog) throws Exception {
        var runtime = new Mf2CatalogRuntime(catalog, 2);
        var independent = new Mf2CatalogRuntime(catalog);
        var other = independent.message("en", "greeting");
        var first = runtime.message("en", "greeting");
        var second = runtime.message("en", "plain");
        check(runtime.message("en", "same") == first, "deduplicated range promotes the first entry");
        try {
            runtime.message("en", "bad");
            throw new AssertionError("Expected syntax error");
        } catch (Mf2Exception expected) {
            check(expected.code().equals(Mf2Parser.parseToModel("Hello {").diagnostics().getFirst().code()),
                    "preserve the parser diagnostic");
        }
        check(runtime.message("en", "empty") != first, "length is part of the cache key");
        check(runtime.message("en", "greeting") == first, "failed parse did not evict a model");
        check(runtime.message("en", "plain") != second, "evict least recently used");
        check(other != first && other.equals(first), "independent runtimes on one reader");
        check(independent.message("en", "same") == other, "eviction stays local to the runtime");
        var uncached = new Mf2CatalogRuntime(catalog, 0);
        check(uncached.message("en", "plain") != uncached.message("en", "plain"), "disabled cache");
        expectInvalid(() -> new Mf2CatalogRuntime(catalog, -1));
    }

    private static void checkConcurrentReaders(Mf2PackedCatalog catalog) throws Exception {
        var runtime = new Mf2CatalogRuntime(catalog, 1);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var reads = new ArrayList<Future<String>>();
            for (int i = 0; i < 100; i++) {
                String locale = i % 2 == 0 ? "en" : "fr";
                String name = Integer.toString(i);
                reads.add(pool.submit(() -> runtime.format(locale, "greeting", Map.of("name", name)).value()));
            }
            for (int i = 0; i < reads.size(); i++) {
                String expected = i % 2 == 0 ? "Hello " + i + "!" : "Bonjour " + i + " !";
                check(reads.get(i).get().equals(expected), "concurrent request state");
            }
        }
    }

    private static void checkWriter() throws Exception {
        Path directory = Files.createTempDirectory("mf2-packed");
        Path file = directory.resolve("test.mf2rb");
        try {
            var sources = PackCatalog.readSources(FIXTURE.resolveSibling("source"));
            Mf2CatalogPacker.write(file, sources);
            check(Files.mismatch(FIXTURE, file) == -1, "fixture must match the Java writer");
            var catalog = Mf2PackedCatalog.open(file);
            var legacy = Mf2PackedCatalog.open(FIXTURE.resolveSibling("catalog.i18n"));
            for (var locale : sources.entrySet()) {
                for (var entry : locale.getValue().entrySet()) {
                    check(catalog.source(locale.getKey(), entry.getKey()).equals(entry.getValue()), "round trip");
                    check(legacy.source(locale.getKey(), entry.getKey()).equals(entry.getValue()), "legacy lookup");
                }
            }
            try {
                Mf2CatalogPacker.write(file, sources);
                throw new AssertionError("Must not overwrite mapped data");
            } catch (FileAlreadyExistsException expected) {
                check(Files.mismatch(FIXTURE, file) == -1, "existing data unchanged");
            }
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(directory);
        }
    }

    private static void checkReplacement() throws Exception {
        Path dir = Files.createTempDirectory("mf2-replace");
        Path oldFile = dir.resolve("en-v1.mf2rb");
        Path newFile = dir.resolve("en-v2.mf2rb");
        try {
            // Equal offsets and lengths in different snapshots must never alias.
            Mf2CatalogPacker.write(oldFile, Map.of("en", Map.of("button", "Save")));
            Mf2CatalogPacker.write(newFile, Map.of("en", Map.of("button", "Send")));
            var oldRuntime = new Mf2CatalogRuntime(Mf2PackedCatalog.open(oldFile));
            check(oldRuntime.format("en", "button", Map.of()).value().equals("Save"), "first snapshot");
            var newRuntime = new Mf2CatalogRuntime(Mf2PackedCatalog.open(newFile));
            check(newRuntime.format("en", "button", Map.of()).value().equals("Send"), "new snapshot");
            check(oldRuntime.format("en", "button", Map.of()).value().equals("Save"), "old snapshot");
        } finally {
            Files.deleteIfExists(oldFile);
            Files.deleteIfExists(newFile);
            Files.deleteIfExists(dir);
        }
    }

    private static void checkInvalidData() throws Exception {
        byte[] bytes = Files.readAllBytes(FIXTURE);
        var header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int table = 12 + header.getInt(8);
        int payload = table + header.getInt(12) * header.getInt(16) * 8;
        reject(Arrays.copyOf(bytes, 12), false);
        reject(Arrays.copyOf(bytes, table), false);
        reject(changed(bytes, 5, '2'), false); // Unknown version MF2002
        reject(changed(bytes, 7, 1), false);
        reject(changed(bytes, 15, 0xff), false);
        reject(changed(bytes, 24, 0xff), false);
        reject(changed(bytes, table, 0), true);
        reject(changed(bytes, table + 7, 0xff), true);
        reject(changed(bytes, payload, 0xff), true);
    }

    private static byte[] changed(byte[] original, int index, int value) {
        byte[] copy = original.clone();
        copy[index] = (byte) value;
        return copy;
    }

    private static void reject(byte[] bytes, boolean onRead) throws Exception {
        Path file = Files.createTempFile("broken-catalog", ".mf2rb");
        try {
            Files.write(file, bytes);
            if (onRead) {
                var catalog = Mf2PackedCatalog.open(file);
                expectInvalid(() -> catalog.source("en", "bad"));
            } else {
                expectInvalid(() -> Mf2PackedCatalog.open(file));
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private interface Attempt { void run() throws Exception; }

    private static void expectInvalid(Attempt attempt) throws Exception {
        try {
            attempt.run();
            throw new AssertionError("Invalid input accepted");
        } catch (IllegalArgumentException expected) {
            // Malformed catalog or invalid configuration.
        }
    }

    private static void check(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
