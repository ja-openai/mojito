package com.box.l10n.mojito.mf2;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;

/** Build-time writer for an immutable, cross-language catalog of UTF-8 sources. */
public final class Mf2CatalogPacker {
    private Mf2CatalogPacker() {}

    /**
     * Writes a new file. The outer keys are locales, the inner keys are message IDs.
     * Packing preserves source verbatim. Validate MF2 syntax separately before publishing.
     */
    public static void write(Path destination, Map<String, ? extends Map<String, String>> sources)
            throws IOException {
        var locales = new TreeSet<>(sources.keySet());
        var ids = new TreeSet<String>();
        sources.values().forEach(messages -> ids.addAll(messages.keySet()));

        var metadata = new ByteArrayOutputStream();
        writeInt(metadata, ids.size());
        writeInt(metadata, locales.size());
        for (String id : ids) writeName(metadata, id);
        for (String locale : locales) writeName(metadata, locale);

        long cells = (long) ids.size() * locales.size();
        long payloadStart = 12L + metadata.size() + cells * 8;
        if (payloadStart > Integer.MAX_VALUE) throw new IllegalArgumentException("Catalog exceeds 2 GiB");
        int tableSize = (int) (cells * 8);
        int textStart = (int) payloadStart;
        ByteBuffer table = ByteBuffer.allocate(tableSize).order(ByteOrder.LITTLE_ENDIAN);
        var payload = new ByteArrayOutputStream();
        var ranges = new HashMap<String, Range>();
        for (String locale : locales) {
            var messages = sources.get(locale);
            for (String id : ids) {
                if (!messages.containsKey(id)) {
                    table.putLong(0);
                    continue;
                }
                String source = messages.get(id);
                Range range = ranges.get(source);
                if (range == null) {
                    byte[] bytes = utf8(source);
                    if (bytes.length > Integer.MAX_VALUE - textStart - payload.size()) {
                        throw new IllegalArgumentException("Catalog exceeds 2 GiB");
                    }
                    range = new Range(payload.size() + 1, bytes.length);
                    payload.writeBytes(bytes);
                    ranges.put(source, range);
                }
                table.putInt(range.offset()).putInt(range.length());
            }
        }

        // Publish only a complete file. Never overwrite an older version that may be mapped.
        Path staging = Files.createTempFile(destination.toAbsolutePath().getParent(), "rb-", ".tmp");
        try {
            try (var out = Files.newOutputStream(staging)) {
                out.write(Mf2PackedCatalog.MAGIC.getBytes(StandardCharsets.US_ASCII));
                writeInt(out, metadata.size());
                metadata.writeTo(out);
                out.write(table.array());
                payload.writeTo(out);
            }
            Files.move(staging, destination);
        } finally {
            Files.deleteIfExists(staging);
        }
    }

    private record Range(int offset, int length) {}

    private static void writeName(ByteArrayOutputStream out, String name) throws IOException {
        byte[] bytes = utf8(name);
        writeInt(out, bytes.length);
        out.writeBytes(bytes);
    }

    private static void writeInt(OutputStream out, int value) throws IOException {
        for (int shift = 0; shift < 32; shift += 8) out.write(value >>> shift);
    }

    private static byte[] utf8(String value) {
        if (value == null || !StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
            throw new IllegalArgumentException("Expected a valid Unicode string");
        }
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
