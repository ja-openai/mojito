package com.box.l10n.mojito.cli.command;

import com.beust.jcommander.Parameter;
import com.box.l10n.mojito.cli.console.ConsoleWriter;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.client.SourceChangeBundleClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

public abstract class SourceChangeBundleCommandSupport extends Command {

  @Autowired SourceChangeBundleClient sourceChangeBundleClient;
  @Autowired ConsoleWriter consoleWriter;

  @Autowired
  @Qualifier("outputIndented")
  ObjectMapper objectMapper;

  @Parameter(
      names = {"--output", "-o"},
      description = "Write JSON to this file; omit or use - for stdout")
  String outputParam;

  ObjectNode readJsonObject(String input) {
    try (var reader = Files.newBufferedReader(Path.of(input))) {
      JsonNode value = objectMapper.readTree(reader);
      if (value instanceof ObjectNode object) return object;
      throw new CommandException("Source-change input must be a JSON object");
    } catch (IOException exception) {
      throw new CommandException("Could not read source-change JSON", exception);
    }
  }

  void preserveInput(String input) {
    if (outputParam != null
        && !outputParam.equals("-")
        && Path.of(input)
            .toAbsolutePath()
            .normalize()
            .equals(Path.of(outputParam).toAbsolutePath().normalize())) {
      throw new CommandException(
          "Use a different --output file to preserve the bundle or request for retries");
    }
  }

  void writeJson(JsonNode value) {
    if (value == null || !value.isObject()) {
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
