package com.box.l10n.mojito.mf2;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Local tool to pack a directory of locale.json source bundles. */
public final class PackCatalog {
    private PackCatalog() {}

    public static void main(String[] args) throws IOException {
        if (args.length != 2) throw new IllegalArgumentException("pack <directory> <new-file.mf2rb>");
        Mf2CatalogPacker.write(Path.of(args[1]), readSources(Path.of(args[0])));
    }

    static Map<String, Map<String, String>> readSources(Path directory) throws IOException {
        var sources = new LinkedHashMap<String, Map<String, String>>();
        try (var files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path path : files) {
                String file = path.getFileName().toString();
                String locale = file.substring(0, file.length() - ".json".length());
                if (locale.isBlank() || !(JsonParser.parse(path) instanceof Map<?, ?> bundle)) {
                    throw new IllegalArgumentException("Expected a locale JSON object in " + file);
                }
                var messages = new LinkedHashMap<String, String>();
                for (var entry : bundle.entrySet()) {
                    Object value = entry.getValue();
                    if (value instanceof Map<?, ?> descriptor) value = descriptor.get("defaultMessage");
                    if (!(value instanceof String source)) {
                        throw new IllegalArgumentException("Expected source text in " + file + " for " + entry.getKey());
                    }
                    messages.put((String) entry.getKey(), source);
                }
                sources.put(locale, messages);
            }
        }
        if (sources.isEmpty()) throw new IllegalArgumentException("No locale files in " + directory);
        return sources;
    }
}
