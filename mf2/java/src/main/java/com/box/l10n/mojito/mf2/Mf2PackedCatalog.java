package com.box.l10n.mojito.mf2;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Read-only mapping of one immutable MF2 resource bundle. Publish updates to a new
 * file and open a fresh catalog. Never modify a mapped file in place.
 */
public final class Mf2PackedCatalog {
    static final String MAGIC = "MF2001\0\0";
    private static final String LEGACY_MAGIC = "RB001\0\0\0";
    private final ByteBuffer data;
    private final Map<String, Integer> columns;
    private final Map<String, Integer> rows;
    private final int tableStart;
    private final int textStart;

    public static Mf2PackedCatalog open(Path path) throws IOException {
        try (var channel = FileChannel.open(path)) {
            long size = channel.size();
            if (size < 20 || size > Integer.MAX_VALUE) throw invalid("file size");
            return new Mf2PackedCatalog(channel.map(FileChannel.MapMode.READ_ONLY, 0, size));
        }
    }

    private Mf2PackedCatalog(ByteBuffer mapping) {
        data = mapping.order(ByteOrder.LITTLE_ENDIAN);
        String magic = decode(0, 8);
        if (!MAGIC.equals(magic) && !LEGACY_MAGIC.equals(magic)) throw invalid("magic");
        int size = data.getInt(8);
        if (size < 8 || size > data.limit() - 12) throw invalid("metadata size");

        tableStart = 12 + size;
        ByteBuffer names = data.slice(12, size).order(ByteOrder.LITTLE_ENDIAN);
        int keys = names.getInt();
        int locales = names.getInt();
        if (keys < 0 || locales < 0 || (long) keys + locales > names.remaining() / 4
                || (long) keys * locales > (data.limit() - tableStart) / 8) {
            throw invalid("dimensions");
        }
        textStart = tableStart + keys * locales * 8;
        columns = readNames(names, keys);
        rows = readNames(names, locales);
        if (names.hasRemaining()) throw invalid("trailing metadata");
    }

    private Map<String, Integer> readNames(ByteBuffer names, int count) {
        var index = new HashMap<String, Integer>();
        for (int i = 0; i < count; i++) {
            if (names.remaining() < 4) throw invalid("missing name length");
            int size = names.getInt();
            if (size < 0 || size > names.remaining()) throw invalid("name length");
            String name = decode(12 + names.position(), size);
            if (index.put(name, i) != null) throw invalid("duplicate name");
            names.position(names.position() + size);
        }
        return index;
    }

    /** Exact lookup of the original source, or null for a missing locale or ID. */
    public String source(String locale, String id) {
        return source(cell(locale, id));
    }

    // One absolute read gives the offset and length. Only zero means missing.
    long cell(String locale, String id) {
        Integer row = rows.get(locale);
        Integer column = columns.get(id);
        if (row == null || column == null) return 0;
        return data.getLong(tableStart + (row * columns.size() + column) * 8);
    }

    String source(long cell) {
        if (cell == 0) return null;
        int offset = (int) cell;
        int length = (int) (cell >>> 32);
        if (offset <= 0 || length < 0 || offset - 1 > data.limit() - textStart - length) {
            throw invalid("value range");
        }
        return decode(textStart + offset - 1, length);
    }

    private String decode(int start, int length) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(data.slice(start, length)).toString();
        } catch (CharacterCodingException error) {
            throw new IllegalArgumentException("Invalid catalog UTF-8", error);
        }
    }

    private static IllegalArgumentException invalid(String reason) {
        return new IllegalArgumentException("Invalid packed catalog: " + reason);
    }
}
