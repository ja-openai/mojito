package com.box.l10n.mojito.fileformat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Local benchmark adapter. All MDX parsing and insertion use the production converter. */
public final class MdxTranslationEvalBridge {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final int MAX_INPUT_BYTES = 2_000_000;

  private MdxTranslationEvalBridge() {}

  public static void main(String[] args) throws Exception {
    ObjectNode result;
    try {
      byte[] input = System.in.readNBytes(MAX_INPUT_BYTES + 1);
      if (input.length > MAX_INPUT_BYTES) {
        throw new IllegalArgumentException("Benchmark input exceeds 2 MB");
      }
      result = evaluate(JSON.readTree(input));
    } catch (Exception exception) {
      result = failure(exception);
    }
    System.out.println(JSON.writeValueAsString(result));
  }

  static ObjectNode evaluate(JsonNode input) {
    try {
      return switch (requiredText(input, "command")) {
        case "extract" -> extract(input);
        case "render" -> render(input);
        case "validate_document" -> validateDocument(input);
        default -> throw new IllegalArgumentException("Unknown benchmark command");
      };
    } catch (RuntimeException exception) {
      return failure(exception);
    }
  }

  private static ObjectNode extract(JsonNode input) {
    JsonNode documents = input.get("documents");
    if (documents == null || !documents.isArray()) {
      throw new IllegalArgumentException("documents must be an array");
    }
    ObjectNode result = success();
    ArrayNode output = result.putArray("documents");
    for (JsonNode entry : documents) {
      String source = requiredText(entry, "content");
      MdxDocument document = parseWithExplicitIds(source);
      LocalizationCatalog catalog =
          LocalizationFileConverters.parseForMojito(
              LocalizationFileFormat.MDX, bytes(source), List.of());
      ObjectNode exported = output.addObject();
      exported.put("id", requiredText(entry, "id"));
      exported.put("path", requiredText(entry, "path"));
      exported.put("content", source);
      ArrayNode units = exported.putArray("units");
      for (MdxDocument.Block block : document.blocks()) {
        if (block.translatable()) {
          ObjectNode unit = units.addObject();
          unit.put("id", block.id());
          unit.put("name", block.id());
          unit.put("source", block.source());
          unit.put("description", catalog.messages().get(block.id()).description());
          unit.put("type", block.type());
          unit.put("depth", block.depth());
          unit.put("line", block.line());
        }
      }
      exported.set("slots", JSON.valueToTree(skeleton(source).slots()));
    }
    return result;
  }

  private static ObjectNode render(JsonNode input) {
    String source = requiredText(input, "source");
    JsonNode rawTargets = input.get("targets");
    if (rawTargets == null || !rawTargets.isObject()) {
      throw new IllegalArgumentException("targets must be an object keyed by unit name");
    }
    Map<String, String> targets = new LinkedHashMap<>();
    rawTargets
        .fields()
        .forEachRemaining(
            entry -> {
              if (!entry.getValue().isTextual()) {
                throw new IllegalArgumentException("Every target must be a string");
              }
              targets.put(entry.getKey(), entry.getValue().textValue());
            });
    requireExactIds(units(parse(source)), targets);
    return success().put("content", reconstruct(source, targets));
  }

  private static ObjectNode validateDocument(JsonNode input) {
    String source = requiredText(input, "source");
    String candidate = requiredText(input, "candidate");
    MdxDocument original = parseWithExplicitIds(source);
    MdxDocument translated = parseWithExplicitIds(candidate);
    Map<String, String> originals = units(original);
    Map<String, String> targets = units(translated);
    requireExactIds(originals, targets);
    if (!new ArrayList<>(originals.keySet()).equals(new ArrayList<>(targets.keySet()))) {
      throw new IllegalArgumentException("Candidate changed document unit order");
    }
    String reconstructed = reconstruct(source, targets);
    if (!reconstructed.equals(candidate)) {
      throw new IllegalArgumentException("Candidate changed immutable MDX template bytes");
    }
    ObjectNode result = success().put("content", reconstructed);
    ArrayNode output = result.putArray("targets");
    targets.forEach(
        (name, target) -> {
          ObjectNode unit = output.addObject();
          unit.put("id", name);
          unit.put("name", name);
          unit.put("source", originals.get(name));
          unit.put("target", target);
        });
    return result;
  }

  private static void requireExactIds(Map<String, String> originals, Map<String, String> targets) {
    if (!originals.keySet().equals(targets.keySet())) {
      throw new IllegalArgumentException("Candidate must contain exactly the original unit IDs");
    }
  }

  private static Map<String, String> units(MdxDocument document) {
    Map<String, String> result = new LinkedHashMap<>();
    document.blocks().stream()
        .filter(MdxDocument.Block::translatable)
        .forEach(block -> result.put(block.id(), block.source()));
    return result;
  }

  private static String reconstruct(String source, Map<String, String> targets) {
    return new String(
        LocalizationFileConverters.renderSkeleton(skeleton(source), targets),
        StandardCharsets.UTF_8);
  }

  private static LocalizationSourceSkeleton skeleton(String source) {
    return LocalizationFileConverters.extractSkeleton(LocalizationFileFormat.MDX, bytes(source));
  }

  private static MdxDocument parseWithExplicitIds(String source) {
    MdxDocument document = parse(source);
    if (!document.hasOnlyExplicitIdentities()) {
      throw new IllegalArgumentException(
          "Whole-document evaluation requires explicit mojito-id values");
    }
    return document;
  }

  private static MdxDocument parse(String source) {
    return MdxDocument.parse(bytes(source));
  }

  private static byte[] bytes(String text) {
    return text.getBytes(StandardCharsets.UTF_8);
  }

  private static String requiredText(JsonNode node, String field) {
    JsonNode value = node == null ? null : node.get(field);
    if (value == null || !value.isTextual()) {
      throw new IllegalArgumentException(field + " must be a string");
    }
    return value.textValue();
  }

  private static ObjectNode success() {
    return JSON.createObjectNode().put("valid", true);
  }

  private static ObjectNode failure(Exception exception) {
    return JSON.createObjectNode()
        .put("valid", false)
        .put(
            "error",
            exception.getMessage() == null
                ? exception.getClass().getSimpleName()
                : exception.getMessage());
  }
}
