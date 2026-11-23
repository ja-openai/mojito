package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.AssetExtraction;
import com.box.l10n.mojito.entity.AssetTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.fileformat.LocalizationFileConverters;
import com.box.l10n.mojito.fileformat.LocalizationFileFormat;
import com.box.l10n.mojito.fileformat.MdxDocument;
import com.box.l10n.mojito.service.assetTextUnit.AssetTextUnitRepository;
import com.box.l10n.mojito.service.assetcontent.AssetContentBlobStorage;
import com.box.l10n.mojito.service.blobstorage.BlobStorageConfigurationProperties;
import com.box.l10n.mojito.service.blobstorage.StructuredBlobStorage;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextProvider.Snapshot;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextQueries.Data;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextQueries.Metadata;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextQueries.Row;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateSourcePromptRuleService.MatchedPromptSuffixes;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateType.CompletionMultiTextUnitInput.TextUnit;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.apache.commons.codec.digest.DigestUtils;

/** Synthetic snapshots backed by the real context providers, without a database or blob service. */
public final class AiTranslateEvaluationFixtures {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final int MAX_FIXTURE_BYTES = 8_000_000;
  private static final MatchedPromptSuffixes NO_SOURCE_RULES =
      new MatchedPromptSuffixes(List.of(), List.of(), null);

  private AiTranslateEvaluationFixtures() {}

  public record Scenario(String id, List<String> locales, JsonNode data, Path baseDirectory) {}

  public record Input(
      List<AiTranslateGeneration.Unit> units,
      Map<Long, Snapshot> documents,
      Map<String, String> screenshotDataUrls,
      JsonNode checks,
      List<String> rubric,
      Map<String, String> fixtureHashes,
      JsonNode validation) {}

  public static List<Scenario> load(Path file) {
    try {
      Path source = file.toRealPath();
      byte[] bytes = read(source);
      JsonNode root = JSON.readTree(bytes);
      List<String> locales = strings(root.path("locales"));
      require(
          !locales.isEmpty() && new HashSet<>(locales).size() == locales.size(),
          "Fixture locales must be nonempty and unique");
      locales.forEach(locale -> require(locale.matches("[A-Za-z0-9_-]+"), "Invalid locale"));
      boolean mdx = root.has("documents");
      JsonNode cases = root.path(mdx ? "documents" : "cases");
      require(cases.isArray() && !cases.isEmpty(), "Fixture cases must be a nonempty array");
      Set<String> ids = new HashSet<>();
      List<Scenario> result = new ArrayList<>();
      for (JsonNode item : cases) {
        require(item.isObject(), "Every case must be an object");
        String id = text(item, "id");
        require(id.matches("[A-Za-z0-9_-]+") && ids.add(id), "Invalid or duplicate case ID");
        ObjectNode data = item.deepCopy();
        data.put("_fixturePath", source.toString());
        data.put("_fixtureSha256", DigestUtils.sha256Hex(bytes));
        if (mdx) {
          loadMdx(data, source.getParent());
        }
        validate(data, locales);
        result.add(new Scenario(id, List.copyOf(locales), data, source.getParent()));
      }
      return List.copyOf(result);
    } catch (IOException exception) {
      throw new UncheckedIOException("Could not read evaluation fixtures", exception);
    }
  }

  private static void loadMdx(ObjectNode data, Path directory) throws IOException {
    Path path = localFile(directory, text(data, "path"));
    byte[] bytes = read(path);
    String source = new String(bytes, StandardCharsets.UTF_8);
    MdxDocument document = MdxDocument.parse(bytes);
    var catalog =
        LocalizationFileConverters.parseForMojito(LocalizationFileFormat.MDX, bytes, List.of());
    ArrayNode units = data.putArray("units");
    ArrayNode selected = data.putArray("selected_ids");
    ObjectNode names = data.putObject("_mdxNames");
    long id = 1;
    int position = 0;
    for (var block : document.blocks()) {
      if (block.translatable()) {
        ObjectNode unit = units.addObject();
        unit.put("id", id);
        unit.put("name", block.id());
        unit.put("source", block.source());
        unit.put("comment", catalog.messages().get(block.id()).description());
        unit.put("position", position);
        unit.put("line", block.line());
        selected.add(id);
        names.put(Long.toString(id++), block.id());
      }
      position++;
    }
    data.put("kind", "mdx");
    data.put("_mdxSource", source);
    data.put("_mdxPath", path.toString());
    data.put("_mdxSha256", DigestUtils.sha256Hex(bytes));
  }

  private static void validate(JsonNode data, List<String> locales) {
    JsonNode rawUnits = data.path("units");
    require(rawUnits.isArray() && !rawUnits.isEmpty(), "Cases need source units");
    Set<Long> ids = new HashSet<>();
    for (JsonNode unit : rawUnits) {
      long id = positiveId(unit.path("id"));
      require(ids.add(id), "Duplicate unit ID");
      require(!text(unit, "source").isEmpty(), "Unit source must be nonempty");
      if (unit.hasNonNull("position")) {
        require(
            unit.path("position").canConvertToInt()
                && unit.path("position").isIntegralNumber()
                && unit.path("position").intValue() >= 0,
            "Invalid fixture position");
      }
      if (unit.hasNonNull("comment")) text(unit, "comment");
    }
    Set<Long> selected = selectedIds(data);
    require(ids.containsAll(selected), "Selected ID outside source scope");
    for (String field : List.of("targets", "previous", "checks")) {
      JsonNode values = data.path(field);
      require(values.isMissingNode() || values.isObject(), field + " must be an object");
      values
          .fieldNames()
          .forEachRemaining(locale -> require(locales.contains(locale), "Unknown fixture locale"));
    }
    for (String locale : locales) {
      JsonNode targets = data.path("targets").path(locale);
      validateIds(targets, ids);
      targets
          .fields()
          .forEachRemaining(
              entry -> {
                require(
                    !selected.contains(Long.parseLong(entry.getKey())),
                    "Selected answer leaked through reference targets");
                require(entry.getValue().isTextual(), "Reference targets must be strings");
              });
      JsonNode previous = data.path("previous").path(locale);
      validateIds(previous, ids);
      previous.forEach(
          value -> {
            text(value, "source");
            text(value, "target");
          });
      JsonNode checks = data.path("checks").path(locale);
      // The MDX manifest intentionally has empty check arrays.
      if (checks.isArray()) require(checks.isEmpty(), "Checks must be keyed by selected unit ID");
      else validateIds(checks, selected);
      checks.forEach(
          probes -> {
            require(probes.isArray(), "Unit probes must be an array");
            probes.forEach(
                probe -> {
                  String kind = text(probe, "kind");
                  require(
                      Set.of("contains", "not_contains", "regex", "not_regex").contains(kind),
                      "Unknown probe kind");
                  String value = text(probe, "value");
                  if (kind.contains("regex")) Pattern.compile(value);
                });
          });
    }
    if (data.has("rubric")) strings(data.path("rubric"));
  }

  public static Input prepare(
      Scenario scenario, String locale, String mode, boolean screenshots, AiTranslateType type) {
    require(scenario.locales().contains(locale), "Locale outside fixture scope");
    validate(scenario.data(), scenario.locales());
    AiTranslateRelatedStringsProvider.Type contextMode =
        AiTranslateRelatedStringsProvider.Type.fromString(mode);
    JsonNode data = scenario.data();
    boolean mdx = data.has("_mdxSource");
    boolean virtual = "virtual".equals(data.path("kind").asText());
    Long branchId = virtual ? null : 1L;
    // Case IDs can reveal the intended answer, so they remain evaluator metadata only.
    String assetPath = mdx ? data.path("path").asText() : "fixture.synthetic";
    String sourceRevision = mdx ? DigestUtils.md5Hex(data.path("_mdxSource").asText()) : null;
    Map<String, String> hashes = new LinkedHashMap<>();
    hashes.put(data.path("_fixturePath").asText(), data.path("_fixtureSha256").asText());
    if (mdx) hashes.put(data.path("_mdxPath").asText(), data.path("_mdxSha256").asText());
    Map<String, String> images = new LinkedHashMap<>();
    String screenshotId = null;
    if (data.hasNonNull("screenshot")) {
      try {
        Path image = localFile(scenario.baseDirectory(), text(data, "screenshot"));
        byte[] bytes = read(image);
        require(
            bytes.length >= 8
                && bytes[0] == (byte) 0x89
                && bytes[1] == 'P'
                && bytes[2] == 'N'
                && bytes[3] == 'G',
            "Screenshot fixture must be PNG");
        hashes.put(image.toString(), DigestUtils.sha256Hex(bytes));
        if (screenshots) {
          screenshotId = UUID.nameUUIDFromBytes(bytes).toString();
          images.put(
              screenshotId, "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes));
        }
      } catch (IOException exception) {
        throw new UncheckedIOException("Could not read screenshot fixture", exception);
      }
    }

    Asset asset = new Asset();
    asset.setId(1L);
    asset.setPath(assetPath);
    AssetExtraction extraction = new AssetExtraction();
    extraction.setId(1L);
    extraction.setAsset(asset);
    Map<Long, TextUnitDTO> dtos = new LinkedHashMap<>();
    Map<Long, List<String>> usages = new LinkedHashMap<>();
    List<AssetTextUnit> assetUnits = new ArrayList<>();
    List<Row> rows = new ArrayList<>();
    Set<Long> selectedIds = selectedIds(data);
    for (JsonNode raw : data.path("units")) {
      long id = raw.path("id").longValue();
      String source = raw.path("source").textValue();
      String comment = optionalText(raw, "comment");
      String name = raw.hasNonNull("name") ? text(raw, "name") : Long.toString(id);
      JsonNode historical = data.path("previous").path(locale).path(Long.toString(id));
      String target =
          historical.isMissingNode()
              ? optionalText(data.path("targets").path(locale), Long.toString(id))
              : text(historical, "target");
      String previousSource = historical.isMissingNode() ? null : text(historical, "source");
      if (screenshotId != null && selectedIds.contains(id)) {
        comment =
            (comment == null || comment.isBlank() ? "" : comment + "\n") + "s:" + screenshotId;
      }
      List<String> locations = fixtureLocations(raw, assetPath, virtual, mdx);
      usages.put(id, locations);
      AssetTextUnit unit = new AssetTextUnit();
      unit.setId(id);
      unit.setAssetExtraction(extraction);
      unit.setName(name);
      unit.setContent(source);
      unit.setComment(comment);
      unit.setUsages(new LinkedHashSet<>(locations));
      assetUnits.add(unit);
      TextUnitDTO dto = new TextUnitDTO();
      dto.setTmTextUnitId(id);
      dto.setAssetTextUnitId(id);
      dto.setAssetId(1L);
      dto.setAssetExtractionId(1L);
      dto.setBranchId(branchId);
      dto.setAssetPath(assetPath);
      dto.setLocaleId(1L);
      dto.setTargetLocale(locale);
      dto.setName(name);
      dto.setSource(source);
      dto.setComment(comment);
      dto.setTarget(target);
      dto.setIncludedInLocalizedFile(historical.isMissingNode());
      dto.setStatus(
          historical.isMissingNode()
              ? TMTextUnitVariant.Status.APPROVED
              : TMTextUnitVariant.Status.TRANSLATION_NEEDED);
      if (!historical.isMissingNode()) {
        dto.setTargetComment(
            "Historical fixture target; not an accepted answer. Previous source: "
                + previousSource);
      }
      if (raw.hasNonNull("messageFormat")) dto.setMessageFormat(text(raw, "messageFormat"));
      dtos.put(id, dto);
      rows.add(
          new Row(
              id,
              name,
              source,
              comment,
              source,
              target,
              dto.getStatus(),
              dto.isIncludedInLocalizedFile(),
              previousSource,
              virtual && raw.hasNonNull("position") ? raw.path("position").intValue() : null));
    }

    var related = new AiTranslateRelatedStringsProvider(fixtureRepository(assetUnits), contextMode);
    Map<Long, Snapshot> documents = new LinkedHashMap<>();
    if (type == AiTranslateType.TARGET_ONLY_DOCUMENT_V1
        && contextMode == AiTranslateRelatedStringsProvider.Type.ASSET) {
      Data snapshot =
          new Data(new Metadata(1L, branchId, 1L, sourceRevision, assetPath), rows, usages);
      var queries =
          new AiTranslateDocumentContextQueries(null) {
            @Override
            public Optional<Data> load(
                Long repositoryId, Long assetId, Long requestedBranch, Long localeId) {
              return Optional.of(snapshot);
            }
          };
      var blobs =
          new AssetContentBlobStorage(
              new StructuredBlobStorage(null), new BlobStorageConfigurationProperties()) {
            @Override
            public Optional<String> get(
                Long assetId, Long branch, String revision, boolean extracted) {
              return mdx ? Optional.of(data.path("_mdxSource").asText()) : Optional.empty();
            }
          };
      var provider = new AiTranslateDocumentContextProvider(queries, blobs);
      Snapshot loaded =
          provider
              .load(asset.getId(), branchId, 1L, 1L)
              .orElseGet(
                  () -> new Snapshot(1L, 1L, "UNKNOWN", List.of(), -1, false, branchId, null));
      selectedIds.forEach(id -> documents.put(id, loaded));
    }
    List<AiTranslateGeneration.Unit> units = new ArrayList<>();
    for (long id : selectedIds) {
      TextUnitDTO dto = dtos.get(id);
      TextUnit.ExistingTarget existing =
          dto.getTarget() == null
              ? null
              : new TextUnit.ExistingTarget(
                  dto.getTarget(),
                  dto.getTargetComment(),
                  !dto.isIncludedInLocalizedFile(),
                  List.of());
      var input =
          new TextUnit(
              id,
              dto.getSource(),
              dto.getComment(),
              existing,
              List.of(),
              documents.containsKey(id) ? List.of() : related.getRelatedStrings(dto));
      units.add(new AiTranslateGeneration.Unit(dto, input, NO_SOURCE_RULES));
    }
    ObjectNode validation = JSON.createObjectNode();
    if (mdx) {
      validation.put("format", "mdx");
      validation.put("source", data.path("_mdxSource").asText());
      validation.set("names", data.path("_mdxNames").deepCopy());
    }
    JsonNode checks = data.path("checks").path(locale);
    if (!checks.isObject()) checks = JSON.createObjectNode();
    return new Input(
        List.copyOf(units),
        Map.copyOf(documents),
        Map.copyOf(images),
        checks.deepCopy(),
        data.has("rubric") ? strings(data.path("rubric")) : List.of(),
        Map.copyOf(hashes),
        validation);
  }

  private static AssetTextUnitRepository fixtureRepository(List<AssetTextUnit> units) {
    return (AssetTextUnitRepository)
        Proxy.newProxyInstance(
            AssetTextUnitRepository.class.getClassLoader(),
            new Class<?>[] {AssetTextUnitRepository.class},
            (proxy, method, arguments) -> {
              if (method.getName().equals("findByAssetExtractionId")) return units;
              throw new UnsupportedOperationException(
                  "Fixture repository only supplies asset membership");
            });
  }

  private static List<String> fixtureLocations(
      JsonNode raw, String assetPath, boolean virtual, boolean mdx) {
    if (raw.has("usages")) return strings(raw.path("usages"));
    if (virtual) return List.of();
    if (mdx) return List.of(assetPath + ":" + raw.path("line").asInt());
    // These are explicitly authored synthetic locations, not recovered repository evidence.
    if (!raw.hasNonNull("position")) return List.of();
    String section = raw.path("section").asText("scope").replaceAll("[^A-Za-z0-9_-]", "_");
    return List.of("fixture/" + section + ".synthetic:" + (raw.path("position").asInt() + 1));
  }

  public static List<String> validateTargets(JsonNode validation, Map<Long, String> targets) {
    if (!"mdx".equals(validation.path("format").asText())) return List.of();
    try {
      Map<String, String> named = new LinkedHashMap<>();
      Set<Long> expected = new HashSet<>();
      validation
          .path("names")
          .fields()
          .forEachRemaining(
              entry -> {
                long id = Long.parseLong(entry.getKey());
                expected.add(id);
                require(targets.get(id) != null, "Missing MDX target");
                named.put(entry.getValue().asText(), targets.get(id));
              });
      require(
          expected.equals(targets.keySet()),
          "MDX target membership differs from the frozen source");
      byte[] source = validation.path("source").asText().getBytes(StandardCharsets.UTF_8);
      byte[] rendered =
          LocalizationFileConverters.renderSkeleton(
              LocalizationFileConverters.extractSkeleton(LocalizationFileFormat.MDX, source),
              named);
      MdxDocument.parse(rendered);
      return List.of();
    } catch (RuntimeException exception) {
      return List.of("MDX validation: " + exception.getMessage());
    }
  }

  private static Set<Long> selectedIds(JsonNode data) {
    JsonNode ids = data.path("selected_ids");
    require(ids.isArray() && !ids.isEmpty(), "Selected IDs must be a nonempty array");
    Set<Long> result = new LinkedHashSet<>();
    ids.forEach(id -> require(result.add(positiveId(id)), "Duplicate selected ID"));
    return result;
  }

  private static void validateIds(JsonNode map, Set<Long> ids) {
    require(map.isMissingNode() || map.isObject(), "Locale values must be keyed by unit ID");
    map.fieldNames()
        .forEachRemaining(
            key -> {
              require(key.matches("[1-9][0-9]*"), "Invalid unit reference");
              require(
                  ids.contains(Long.parseLong(key)), "Reference outside source or selected scope");
            });
  }

  private static long positiveId(JsonNode id) {
    require(
        id.isIntegralNumber() && id.canConvertToLong() && id.longValue() > 0,
        "Unit IDs must be positive integers");
    return id.longValue();
  }

  private static List<String> strings(JsonNode array) {
    require(array.isArray(), "Expected an array of strings");
    List<String> values = new ArrayList<>();
    array.forEach(
        value -> {
          require(value.isTextual(), "Expected a string");
          values.add(value.textValue());
        });
    return List.copyOf(values);
  }

  private static String text(JsonNode object, String field) {
    require(object.path(field).isTextual(), "Expected string field: " + field);
    return object.path(field).textValue();
  }

  private static String optionalText(JsonNode object, String field) {
    return object.hasNonNull(field) ? text(object, field) : null;
  }

  private static Path localFile(Path base, String name) throws IOException {
    Path file = Path.of(name);
    require(!file.isAbsolute(), "Fixture assets must use relative paths");
    Path resolved = base.resolve(file).toRealPath();
    require(resolved.startsWith(base.toRealPath()), "Fixture asset escapes its directory");
    return resolved;
  }

  private static byte[] read(Path path) throws IOException {
    require(Files.size(path) <= MAX_FIXTURE_BYTES, "Fixture exceeds 8 MB");
    return Files.readAllBytes(path);
  }

  private static void require(boolean condition, String message) {
    if (!condition) throw new IllegalArgumentException(message);
  }
}
