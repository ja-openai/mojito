package com.box.l10n.mojito.cli.command;

import com.beust.jcommander.Parameter;
import com.box.l10n.mojito.cli.console.ConsoleWriter;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.client.SourceChangeBundleClient;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeBundle;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

public abstract class SourceChangeBundleCommandSupport extends Command {

  // Workbench includes display settings alongside the exact, replayable requests.
  @JsonIgnoreProperties({
    "search",
    "find",
    "replacement",
    "targetMode",
    "targetStatus",
    "targetLocales",
    "aiInstructions",
    "excludedSources"
  })
  @JsonInclude(JsonInclude.Include.NON_NULL)
  record BundleCollection(
      String importId,
      List<SourceChangeBundle> bundles,
      List<String> itemIds,
      Long scannedSources,
      Long unchangedSources,
      Long changedSources,
      String format,
      Boolean dryRun) {}

  @Autowired SourceChangeBundleClient sourceChangeBundleClient;
  @Autowired ConsoleWriter consoleWriter;

  @Autowired
  @Qualifier("outputIndented")
  ObjectMapper objectMapper;

  @Parameter(
      names = {"--output", "-o"},
      description = "Write JSON to this file; omit or use - for stdout")
  String outputParam;

  <T> T readInput(String input, Class<T> type) {
    try {
      T value = objectMapper.readValue(Path.of(input).toFile(), type);
      if (value == null) throw new CommandException("Source-change input must be a JSON object");
      return value;
    } catch (IOException exception) {
      throw new CommandException("Could not read source-change JSON", exception);
    }
  }

  <T> T decode(ObjectNode value, Class<T> type) {
    try {
      return objectMapper.treeToValue(value, type);
    } catch (JsonProcessingException exception) {
      throw new CommandException(
          "Invalid source-change " + type.getSimpleName() + ": " + exception.getOriginalMessage(),
          exception);
    }
  }

  void preserveInput(String input) {
    if (outputParam == null || outputParam.equals("-")) return;
    Path inputPath = Path.of(input).toAbsolutePath().normalize();
    Path outputPath = Path.of(outputParam).toAbsolutePath().normalize();
    try {
      if (inputPath.equals(outputPath)
          || (Files.exists(outputPath) && Files.isSameFile(inputPath, outputPath))) {
        throw new CommandException(
            "Use a different --output file to preserve the bundle or request for retries");
      }
    } catch (IOException exception) {
      throw new CommandException("Could not verify the output file", exception);
    }
  }

  void writeJson(Object value) {
    if (value == null) {
      throw new CommandException("Source-change service returned no JSON object");
    }
    try {
      String json = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(value);
      if (outputParam == null || outputParam.equals("-")) {
        consoleWriter.a(json).println();
      } else {
        Files.writeString(Path.of(outputParam), json + "\n");
      }
    } catch (IOException exception) {
      throw new CommandException("Could not write source-change JSON", exception);
    }
  }
}
