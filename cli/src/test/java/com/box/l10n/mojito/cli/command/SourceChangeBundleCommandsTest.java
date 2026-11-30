package com.box.l10n.mojito.cli.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Answers.RETURNS_SELF;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.beust.jcommander.JCommander;
import com.box.l10n.mojito.cli.console.ConsoleWriter;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.client.SourceChangeBundleClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

class SourceChangeBundleCommandsTest {
  @TempDir Path temporary;
  private final ObjectMapper mapper = new ObjectMapper();
  private final SourceChangeBundleClient client = mock(SourceChangeBundleClient.class);
  private final ConsoleWriter console = mock(ConsoleWriter.class, RETURNS_SELF);

  @Test
  void parsesPublicCommandNamesAndSelectorsAndExportsJson() throws Exception {
    var export = new SourceChangeExportCommand();
    configure(export);
    var save = new SourceChangeSaveCommand();
    JCommander commander = new JCommander();
    commander.addCommand(export);
    commander.addCommand(save);
    commander.parse(
        "source-change-export",
        "--text-unit-ids",
        "3,7",
        "--locales",
        "fr",
        "de",
        "-o",
        temporary.resolve("bundle.json").toString());
    JsonNode bundle = bundle(false);
    when(client.export(List.of(3L, 7L), List.of("fr", "de"))).thenReturn(bundle);

    export.execute();

    assertThat(commander.getCommands()).containsKeys("source-change-export", "source-change-save");
    assertThat(mapper.readTree(Files.readString(temporary.resolve("bundle.json"))))
        .isEqualTo(bundle);
    verifyNoInteractions(console);
  }

  @Test
  void defaultExportPrintsOnlyTheJsonBundle() throws Exception {
    var command = new SourceChangeExportCommand();
    configure(command);
    command.textUnitIdsParam = List.of(3L);
    JsonNode bundle = bundle(true);
    when(client.export(List.of(3L), null)).thenReturn(bundle);

    command.execute();

    var printed = ArgumentCaptor.forClass(String.class);
    verify(console).a(printed.capture());
    assertThat(mapper.readTree(printed.getValue())).isEqualTo(bundle);
  }

  @Test
  void refusesInvalidSelectorsWithoutMakingARequest() {
    var command = new SourceChangeExportCommand();
    configure(command);
    command.textUnitIdsParam = List.of(0L);

    assertThatThrownBy(command::execute).isInstanceOf(CommandException.class);
    verifyNoInteractions(client);
  }

  @Test
  void saveAlwaysPreviewsUnlessApplyIsExplicitEvenIfTheFileSaysFalse() throws Exception {
    var command = saveCommand();
    JsonNode original = bundle(false);
    Files.writeString(Path.of(command.inputParam), original.toString());
    JsonNode result = result("PREVIEWED", "NONE");
    when(client.save(any())).thenReturn(result);

    command.execute();

    var sent = ArgumentCaptor.forClass(JsonNode.class);
    verify(client).save(sent.capture());
    assertThat(sent.getValue().path("dryRun").asBoolean()).isTrue();
    assertThat(sent.getValue().path("importId")).isEqualTo(original.path("importId"));
    assertThat(sent.getValue().path("strings")).isEqualTo(original.path("strings"));
    assertThat(mapper.readTree(Files.readString(Path.of(command.inputParam)))).isEqualTo(original);
    assertThat(mapper.readTree(Files.readString(Path.of(command.outputParam)))).isEqualTo(result);
  }

  @Test
  void explicitApplyChangesOnlyDryRunAndPreservesTheImportId() throws Exception {
    var command = saveCommand();
    new JCommander(command).parse("-i", command.inputParam, "--apply", "-o", command.outputParam);
    Files.writeString(Path.of(command.inputParam), bundle(true).toString());
    when(client.save(any())).thenReturn(result("REPLAYED", "CREATED"));

    command.execute();

    var sent = ArgumentCaptor.forClass(JsonNode.class);
    verify(client).save(sent.capture());
    assertThat(sent.getValue().path("dryRun").asBoolean()).isFalse();
    assertThat(sent.getValue().path("importId").asText())
        .isEqualTo("27d72955-8375-4c99-bf4a-5c9bb0997c1a");
  }

  @Test
  void partialFailuresKeepReceiptsAndExitNonzero() throws Exception {
    var command = saveCommand();
    Files.writeString(Path.of(command.inputParam), bundle(true).toString());
    JsonNode result =
        mapper.readTree(
            """
        {"strings":[{"itemId":"one","status":"APPLIED","newTmTextUnitId":8},
          {"itemId":"two","status":"CONFLICT","error":"Donor changed"}],
          "reviewProject":{"status":"NONE"}}
        """);
    when(client.save(any())).thenReturn(result);

    assertThatThrownBy(command::execute)
        .isInstanceOf(CommandWithExitStatusException.class)
        .extracting(e -> ((CommandWithExitStatusException) e).getExitCode())
        .isEqualTo(2);
    assertThat(mapper.readTree(Files.readString(Path.of(command.outputParam)))).isEqualTo(result);
  }

  @Test
  void reviewFailureAlsoExitsNonzeroAndLeavesSourceReceipts() throws Exception {
    var command = saveCommand();
    Files.writeString(Path.of(command.inputParam), bundle(true).toString());
    when(client.save(any())).thenReturn(result("APPLIED", "FAILED"));

    assertThatThrownBy(command::execute).isInstanceOf(CommandWithExitStatusException.class);
    assertThat(
            mapper
                .readTree(Files.readString(Path.of(command.outputParam)))
                .at("/strings/0/status")
                .asText())
        .isEqualTo("APPLIED");
  }

  @Test
  void malformedOrNonobjectJsonDoesNotCallTheService() throws Exception {
    var command = saveCommand();
    for (String input : List.of("{", "[]", "null")) {
      Files.writeString(Path.of(command.inputParam), input);
      assertThatThrownBy(command::execute).isInstanceOf(CommandException.class);
    }
    verifyNoInteractions(client);
  }

  @Test
  void doesNotOverwriteTheInputBundleWithReceipts() throws Exception {
    var command = saveCommand();
    command.outputParam = command.inputParam;
    Files.writeString(Path.of(command.inputParam), bundle(true).toString());

    assertThatThrownBy(command::execute)
        .isInstanceOf(CommandException.class)
        .hasMessageContaining("preserve the bundle");
    verifyNoInteractions(client);
  }

  @Test
  void unknownOrEmptyResultStatusesDoNotSilentlySucceed() throws Exception {
    assertThat(SourceChangeSaveCommand.hasFailures(result("INVALID", "NONE"))).isTrue();
    assertThat(SourceChangeSaveCommand.hasFailures(result("PENDING", "NONE"))).isTrue();
    assertThat(SourceChangeSaveCommand.hasFailures(mapper.readTree("{\"strings\":[]}"))).isTrue();
  }

  private SourceChangeSaveCommand saveCommand() {
    var command = new SourceChangeSaveCommand();
    configure(command);
    command.inputParam = temporary.resolve("bundle.json").toString();
    command.outputParam = temporary.resolve("receipt.json").toString();
    return command;
  }

  private void configure(SourceChangeBundleCommandSupport command) {
    command.sourceChangeBundleClient = client;
    command.consoleWriter = console;
    command.objectMapper = mapper;
  }

  private JsonNode bundle(boolean dryRun) throws Exception {
    return mapper.readTree(
        """
        {"importId":"27d72955-8375-4c99-bf4a-5c9bb0997c1a","dryRun":%s,
          "strings":[{"itemId":"one","tmTextUnitId":3,"source":"It's ready",
            "newSource":"It’s ready","translations":[{"locale":"fr","target":"Prêt",
              "newTarget":"Prêt","tmTextUnitVariantId":4,"decision":"REUSE"}]}]}
        """
            .formatted(dryRun));
  }

  private JsonNode result(String sourceStatus, String reviewStatus) throws Exception {
    return mapper.readTree(
        """
        {"strings":[{"itemId":"one","newTmTextUnitId":8,"status":"%s"}],
          "reviewProject":{"status":"%s"}}
        """
            .formatted(sourceStatus, reviewStatus));
  }
}
