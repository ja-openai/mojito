package com.box.l10n.mojito.cli.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Answers.RETURNS_SELF;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.beust.jcommander.JCommander;
import com.box.l10n.mojito.cli.console.ConsoleWriter;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.client.SourceChangeBundleClient;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeBundle;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeItemResult;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeItemStatus;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeSaveResult;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

class SourceChangeBundleCommandsTest {
  private static final String IMPORT_ID = "27d72955-8375-4c99-bf4a-5c9bb0997c1a";
  @TempDir Path temporary;
  private final ObjectMapper objectMapper = new ObjectMapper();
  private final SourceChangeBundleClient sourceChangeBundleClient =
      mock(SourceChangeBundleClient.class);
  private final SourceChangeBundleReader sourceChangeBundleReader =
      mock(SourceChangeBundleReader.class);
  private final ConsoleWriter consoleWriter = mock(ConsoleWriter.class, RETURNS_SELF);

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
    SourceChangeBundle bundle = bundle(false);
    when(sourceChangeBundleReader.readItems(eq(List.of(3L, 7L)), eq(List.of("fr", "de")), any()))
        .thenReturn(bundle.strings());

    export.execute();

    assertThat(commander.getCommands()).containsKeys("source-change-export", "source-change-save");
    assertThat(
            objectMapper.readValue(
                temporary.resolve("bundle.json").toFile(), SourceChangeBundle.class))
        .extracting(SourceChangeBundle::dryRun, SourceChangeBundle::strings)
        .containsExactly(true, bundle.strings());
    verifyNoInteractions(consoleWriter);
  }

  @Test
  void defaultExportPrintsOnlyTheJsonBundle() throws Exception {
    var command = new SourceChangeExportCommand();
    configure(command);
    command.textUnitIdsParam = List.of(3L);
    SourceChangeBundle bundle = bundle(true);
    when(sourceChangeBundleReader.readItems(eq(List.of(3L)), isNull(), any()))
        .thenReturn(bundle.strings());

    command.execute();

    var printed = ArgumentCaptor.forClass(String.class);
    verify(consoleWriter).a(printed.capture());
    assertThat(objectMapper.readValue(printed.getValue(), SourceChangeBundle.class))
        .extracting(SourceChangeBundle::dryRun, SourceChangeBundle::strings)
        .containsExactly(true, bundle.strings());
  }

  @Test
  void refusesInvalidSelectorsWithoutMakingARequest() {
    var command = new SourceChangeExportCommand();
    configure(command);
    command.textUnitIdsParam = List.of(0L);

    assertThatThrownBy(command::execute).isInstanceOf(CommandException.class);
    verifyNoInteractions(sourceChangeBundleClient);
  }

  @Test
  void saveAlwaysPreviewsUnlessApplyIsExplicitEvenIfTheFileSaysFalse() throws Exception {
    var command = saveCommand();
    SourceChangeBundle original = bundle(false);
    Files.writeString(Path.of(command.inputParam), objectMapper.writeValueAsString(original));
    SourceChangeSaveResult result = result(true, SourceChangeItemStatus.PREVIEWED);
    when(sourceChangeBundleClient.save(any())).thenReturn(result);

    command.execute();

    var sent = ArgumentCaptor.forClass(SourceChangeBundle.class);
    verify(sourceChangeBundleClient).save(sent.capture());
    assertThat(sent.getValue().dryRun()).isTrue();
    assertThat(sent.getValue().importId()).isEqualTo(original.importId());
    assertThat(sent.getValue().strings()).isEqualTo(original.strings());
    assertThat(
            objectMapper.readValue(Path.of(command.inputParam).toFile(), SourceChangeBundle.class))
        .isEqualTo(original);
    assertThat(
            objectMapper.readValue(
                Path.of(command.outputParam).toFile(), SourceChangeSaveResult.class))
        .isEqualTo(result);
  }

  @Test
  void explicitApplyChangesOnlyDryRunAndPreservesTheImportId() throws Exception {
    var command = saveCommand();
    new JCommander(command).parse("-i", command.inputParam, "--apply", "-o", command.outputParam);
    Files.writeString(Path.of(command.inputParam), objectMapper.writeValueAsString(bundle(true)));
    when(sourceChangeBundleClient.save(any()))
        .thenReturn(result(false, SourceChangeItemStatus.REPLAYED));

    command.execute();

    var sent = ArgumentCaptor.forClass(SourceChangeBundle.class);
    verify(sourceChangeBundleClient).save(sent.capture());
    assertThat(sent.getValue().dryRun()).isFalse();
    assertThat(sent.getValue())
        .isEqualTo(new SourceChangeBundle(IMPORT_ID, false, bundle(true).strings()));
  }

  @Test
  void previewRecognizesPreviouslyAppliedItems() throws Exception {
    var command = saveCommand();
    objectMapper.writeValue(Path.of(command.inputParam).toFile(), bundle(false));
    var replay = result(true, SourceChangeItemStatus.REPLAYED);
    when(sourceChangeBundleClient.save(any())).thenReturn(replay);

    command.execute();

    assertThat(
            objectMapper.readValue(
                Path.of(command.outputParam).toFile(), SourceChangeSaveResult.class))
        .isEqualTo(replay);
  }

  @Test
  void partialFailuresKeepReceiptsAndExitNonzero() throws Exception {
    var command = saveCommand();
    SourceChangeSaveResult result =
        new SourceChangeSaveResult(
            IMPORT_ID,
            true,
            List.of(
                new SourceChangeItemResult(
                    "one", 3L, 8L, SourceChangeItemStatus.PREVIEWED, List.of(), null),
                new SourceChangeItemResult(
                    "two", 4L, null, SourceChangeItemStatus.CONFLICT, List.of(), "Donor changed")));
    var input = objectMapper.valueToTree(bundle(true));
    ((ArrayNode) input.path("strings")).addObject().put("itemId", "two");
    Files.writeString(Path.of(command.inputParam), input.toString());
    when(sourceChangeBundleClient.save(any())).thenReturn(result);

    assertThatThrownBy(command::execute)
        .isInstanceOf(CommandWithExitStatusException.class)
        .extracting(e -> ((CommandWithExitStatusException) e).getExitCode())
        .isEqualTo(2);
    assertThat(
            objectMapper.readValue(
                Path.of(command.outputParam).toFile(), SourceChangeSaveResult.class))
        .isEqualTo(result);
  }

  @Test
  void malformedOrNonobjectJsonDoesNotCallTheService() throws Exception {
    var command = saveCommand();
    for (String input :
        List.of(
            "{",
            "[]",
            "null",
            "{\"reviewProject\":{}}",
            "{\"strings\":[{\"translations\":[{\"updatePolicy\":\"KEEP\"}]}]}")) {
      Files.writeString(Path.of(command.inputParam), input);
      assertThatThrownBy(command::execute).isInstanceOf(CommandException.class);
    }
    verifyNoInteractions(sourceChangeBundleClient);
  }

  @Test
  void applyRejectsRetiredAndMalformedWriteInstructionsBeforeSaving() throws Exception {
    var command = saveCommand();
    command.applyParam = true;
    for (String source :
        List.of(
            "{\"existingTranslationPolicy\":\"OVERWRITE\"}",
            "{\"destinationFingerprint\":\"previous-preview\"}",
            "{\"translations\":[{\"decision\":1}]}",
            "{\"translations\":[{\"statusPolicy\":2}]}")) {
      Files.writeString(
          Path.of(command.inputParam),
          "{\"importId\":\"" + IMPORT_ID + "\",\"strings\":[" + source + "]}");
      assertThatThrownBy(command::execute).isInstanceOf(CommandException.class);
    }
    verifyNoInteractions(sourceChangeBundleClient);
  }

  @Test
  void doesNotOverwriteTheInputBundleWithReceipts() throws Exception {
    var command = saveCommand();
    command.outputParam = command.inputParam;
    Files.writeString(Path.of(command.inputParam), objectMapper.writeValueAsString(bundle(true)));

    assertThatThrownBy(command::execute)
        .isInstanceOf(CommandException.class)
        .hasMessageContaining("preserve the bundle");
    verifyNoInteractions(sourceChangeBundleClient);
  }

  @Test
  void preservesInputWhenOutputIsAHardLink() throws Exception {
    var command = saveCommand();
    Path input = Path.of(command.inputParam);
    String original = objectMapper.writeValueAsString(bundle(true));
    Files.writeString(input, original);
    Files.createLink(Path.of(command.outputParam), input);
    assertThatThrownBy(command::execute).isInstanceOf(CommandException.class);
    assertThat(Files.readString(input)).isEqualTo(original);
    verifyNoInteractions(sourceChangeBundleClient);
  }

  @Test
  void rejectedMissingOrWrongModeStatusesDoNotSilentlySucceed() {
    assertThat(SourceChangeSaveCommand.hasFailures(result(true, SourceChangeItemStatus.INVALID)))
        .isTrue();
    assertThat(SourceChangeSaveCommand.hasFailures(result(true, SourceChangeItemStatus.APPLIED)))
        .isTrue();
    assertThat(SourceChangeSaveCommand.hasFailures(result(false, SourceChangeItemStatus.PREVIEWED)))
        .isTrue();
    assertThat(SourceChangeSaveCommand.hasFailures(result(false, null))).isTrue();
    assertThat(
            SourceChangeSaveCommand.hasFailures(
                new SourceChangeSaveResult(IMPORT_ID, true, List.of())))
        .isTrue();
  }

  private SourceChangeSaveCommand saveCommand() {
    var command = new SourceChangeSaveCommand();
    configure(command);
    command.inputParam = temporary.resolve("bundle.json").toString();
    command.outputParam = temporary.resolve("receipt.json").toString();
    return command;
  }

  private void configure(SourceChangeBundleCommandSupport command) {
    command.sourceChangeBundleClient = sourceChangeBundleClient;
    if (command instanceof SourceChangeExportCommand export)
      export.sourceChangeBundleReader = sourceChangeBundleReader;
    command.consoleWriter = consoleWriter;
    command.objectMapper = objectMapper;
  }

  private SourceChangeBundle bundle(boolean dryRun) throws Exception {
    return objectMapper.readValue(
        """
        {"importId":"27d72955-8375-4c99-bf4a-5c9bb0997c1a","dryRun":%s,
          "strings":[{"itemId":"one","tmTextUnitId":3,"source":"It's ready",
            "newSource":"It’s ready","translations":[{"locale":"fr","target":"Prêt",
              "newTarget":"Prêt","tmTextUnitVariantId":4,"decision":"REUSE"}]}]}
        """
            .formatted(dryRun),
        SourceChangeBundle.class);
  }

  private SourceChangeSaveResult result(boolean dryRun, SourceChangeItemStatus status) {
    return new SourceChangeSaveResult(
        IMPORT_ID,
        dryRun,
        List.of(new SourceChangeItemResult("one", 3L, 8L, status, List.of(), null)));
  }
}
