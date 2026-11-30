package com.box.l10n.mojito.cli.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.client.SourceChangeBundleClient;
import com.box.l10n.mojito.rest.client.TextUnitClient;
import com.box.l10n.mojito.rest.client.TextUnitClient.TextUnit;
import com.box.l10n.mojito.rest.client.TextUnitClient.TextUnitSearchBody;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeBundle;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeItem;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeItemResult;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeItemStatus;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeSaveResult;
import com.box.l10n.mojito.rest.entity.Locale;
import com.box.l10n.mojito.rest.entity.Repository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.web.client.ResourceAccessException;

class SourceChangeSearchCommandsTest {
  @TempDir Path temporary;
  private final ObjectMapper objectMapper = new ObjectMapper();
  private final SourceChangeBundleClient sourceChangeBundleClient =
      mock(SourceChangeBundleClient.class);
  private final TextUnitClient textUnitClient = mock(TextUnitClient.class);
  private final CommandHelper commandHelper = mock(CommandHelper.class);
  private static final String IMPORT_ID = "27d72955-8375-4c99-bf4a-5c9bb0997c1a";

  @Test
  void pagesTheRegularSearchAndReadsTranslationsForEveryChangedSource() throws Exception {
    var command = searchCommand();
    var source = row(1, "It's ready", "de", 1);
    var french = row(1, "It's ready", "fr", 2);
    var untranslated = row(1, "It's ready", "it", 3);
    var firstPage = new ArrayList<TextUnit>();
    firstPage.add(french);
    for (int id = 2; id <= 1000; id++) firstPage.add(row(id, "Ready " + id, "fr", 2));
    var last = row(1001, "Ready", "fr", 2);
    var repository = new Repository();
    var locale = new Locale();
    locale.setBcp47Tag("de");
    repository.setSourceLocale(locale);
    when(commandHelper.findRepositoryByName("sample")).thenReturn(repository);
    when(textUnitClient.searchTextUnits(any()))
        .thenAnswer(
            call -> {
              TextUnitSearchBody query = call.getArgument(0);
              assertThat(query.isOrderedByTextUnitId()).isTrue();
              if (query.getTmTextUnitIds() != null) {
                assertThat(query.getTmTextUnitIds()).containsExactly(1L);
                assertThat(query.getLocaleTags()).isNull();
                return List.of(source, french, untranslated);
              }
              assertThat(query.getRepositoryIds()).containsExactly(1L);
              assertThat(query.getLocaleTags()).containsExactly("fr");
              assertThat(query.getStatusFilter())
                  .isEqualTo(TextUnitClient.StatusFilter.NOT_ACCEPTED);
              return query.getOffset() == 0 ? firstPage : List.of(last);
            });

    command.execute();

    var result = output(command);
    assertThat(result.path("scannedSources").asInt()).isEqualTo(1001);
    assertThat(result.path("unchangedSources").asInt()).isEqualTo(1000);
    assertThat(result.path("changedSources").asInt()).isEqualTo(1);
    assertThat(result.at("/bundles/0/strings/0/newSource").asText()).isEqualTo("It’s ready");
    var translations = result.at("/bundles/0/strings/0/translations");
    assertThat(translations).hasSize(2);
    assertThat(translations.get(0).path("locale").asText()).isEqualTo("fr");
    assertThat(translations.get(0).path("decision").asText()).isEqualTo("REUSE");
    assertThat(translations.get(1).path("decision").asText()).isEqualTo("SKIP");
    assertThat(translations.get(1).hasNonNull("status")).isFalse();
    verify(textUnitClient, times(3)).searchTextUnits(any());
    verifyNoInteractions(sourceChangeBundleClient);
  }

  private TextUnit row(long id, String source, String locale, int localeId) throws Exception {
    var fields =
        objectMapper
            .createObjectNode()
            .put("tmTextUnitId", id)
            .put("repositoryName", "sample")
            .put("source", source)
            .put("name", "ready_" + id)
            .put("assetId", 1)
            .put("localeId", localeId)
            .put("targetLocale", locale);
    fields.put("status", "TRANSLATION_NEEDED");
    if (locale.equals("fr"))
      fields.put("target", "Prêt").put("status", "APPROVED").put("tmTextUnitVariantId", 8);
    return objectMapper.treeToValue(fields, TextUnit.class);
  }

  @Test
  void unknownSearchFilterCannotBroadenAnExport() throws Exception {
    var command = searchCommand();
    Files.writeString(
        Path.of(command.inputParam), "{\"search\":{\"repositoryIds\":[1],\"unknownFilter\":true}}");
    assertThatThrownBy(command::execute).isInstanceOf(CommandException.class);
    verifyNoInteractions(sourceChangeBundleClient);
  }

  @Test
  void previewsEveryBundleEvenWhenFileRequestsApply() throws Exception {
    var command = saveCommand();
    writeCollection(command);
    when(sourceChangeBundleClient.save(any()))
        .thenReturn(
            receipt(SourceChangeItemStatus.PREVIEWED, "one"),
            receipt(SourceChangeItemStatus.PREVIEWED, "two"));

    command.execute();

    var sent = ArgumentCaptor.forClass(SourceChangeBundle.class);
    verify(sourceChangeBundleClient, times(2)).save(sent.capture());
    assertThat(sent.getAllValues()).allMatch(SourceChangeBundle::dryRun);
  }

  @Test
  void sourceConflictsKeepAllReceipts() throws Exception {
    var command = saveCommand();
    command.applyParam = true;
    writeCollection(command);
    when(sourceChangeBundleClient.save(any()))
        .thenReturn(
            receipt(SourceChangeItemStatus.APPLIED, "one"),
            receipt(SourceChangeItemStatus.CONFLICT, "two"));

    assertThatThrownBy(command::execute).isInstanceOf(CommandWithExitStatusException.class);

    assertThat(output(command).path("bundles")).hasSize(2);
  }

  @Test
  void uncertainPageFailurePreservesEarlierReceiptsForRetry() throws Exception {
    var command = saveCommand();
    command.applyParam = true;
    writeCollection(command);
    when(sourceChangeBundleClient.save(any()))
        .thenReturn(receipt(SourceChangeItemStatus.APPLIED, "one"))
        .thenThrow(new ResourceAccessException("timeout"));

    assertThatThrownBy(command::execute).isInstanceOf(CommandWithExitStatusException.class);

    JsonNode output = output(command);
    assertThat(output.at("/bundles/0/strings/0/status").asText()).isEqualTo("APPLIED");
    assertThat(output.path("error").asText()).contains("retry the same collection");
  }

  @Test
  void validatesEveryPageBeforeApplyingTheFirst() throws Exception {
    var command = saveCommand();
    command.applyParam = true;
    ObjectNode collection = collection();
    ((ObjectNode) collection.at("/bundles/1")).put("importId", "different");
    Files.writeString(Path.of(command.inputParam), collection.toString());

    assertThatThrownBy(command::execute).isInstanceOf(CommandException.class);
    verifyNoInteractions(sourceChangeBundleClient);
  }

  @Test
  void acceptsWorkbenchRetryManifestAndStillRequiresExplicitApply() throws Exception {
    var command = saveCommand();
    ObjectNode collection = collection();
    collection.put("format", "source-change-batch-v1");
    collection.put("find", "'").put("replacement", "’");
    var search =
        collection.putObject("search").put("searchAttribute", "source").put("searchText", "ready");
    search.putArray("repositoryIds").add(1);
    search.putArray("localeTags").add("fr");
    collection
        .put("targetMode", "ai")
        .put("aiInstructions", "Use sentence case")
        .put("targetStatus", "AI");
    collection.putArray("targetLocales").add("fr");
    collection.putArray("excludedSources");
    collection.put("scannedSources", 3).put("unchangedSources", 1).put("changedSources", 2);
    collection.putArray("itemIds").add("one").add("two");
    for (JsonNode bundle : collection.path("bundles")) ((ObjectNode) bundle).put("dryRun", false);
    Files.writeString(Path.of(command.inputParam), collection.toString());
    when(sourceChangeBundleClient.save(any()))
        .thenReturn(
            receipt(SourceChangeItemStatus.PREVIEWED, "one"),
            receipt(SourceChangeItemStatus.PREVIEWED, "two"));

    command.execute();

    var requests = ArgumentCaptor.forClass(SourceChangeBundle.class);
    verify(sourceChangeBundleClient, times(2)).save(requests.capture());
    assertThat(requests.getAllValues()).allMatch(SourceChangeBundle::dryRun);
    for (int i = 0; i < requests.getAllValues().size(); i++) {
      assertThat(requests.getAllValues().get(i).strings())
          .isEqualTo(
              objectMapper
                  .treeToValue(collection.path("bundles").get(i), SourceChangeBundle.class)
                  .strings());
    }
  }

  @Test
  void rejectsIncompleteWorkbenchRetryManifestBeforeAnyWrites() throws Exception {
    var command = saveCommand();
    command.applyParam = true;
    ObjectNode collection = collection();
    collection.putArray("itemIds").add("one").add("two").add("missing");
    Files.writeString(Path.of(command.inputParam), collection.toString());

    assertThatThrownBy(command::execute)
        .hasMessageContaining("must match all bundled source items");
    collection.putNull("itemIds");
    Files.writeString(Path.of(command.inputParam), collection.toString());
    assertThatThrownBy(command::execute).hasMessageContaining("itemIds");
    collection.remove("itemIds");
    collection.put("format", "source-change-batch-v1");
    Files.writeString(Path.of(command.inputParam), collection.toString());
    assertThatThrownBy(command::execute).hasMessageContaining("itemIds");
    verifyNoInteractions(sourceChangeBundleClient);
  }

  @Test
  void mismatchedPageReceiptsStopBeforeFurtherWritesAndRetainPartialResults() throws Exception {
    var command = saveCommand();
    command.applyParam = true;
    ObjectNode collection = collection();
    ArrayNode bundles = (ArrayNode) collection.path("bundles");
    ((ArrayNode) bundles.get(1).path("strings")).addObject().put("itemId", "three");
    bundles.add(objectMapper.<ObjectNode>valueToTree(bundle("four")));
    Files.writeString(Path.of(command.inputParam), collection.toString());
    var complete = receipt(SourceChangeItemStatus.APPLIED, "two", "three");
    var malformed =
        List.of(
            receipt(SourceChangeItemStatus.APPLIED, "two"),
            receipt(SourceChangeItemStatus.APPLIED, "two", "two"),
            receipt(SourceChangeItemStatus.APPLIED, "two", "unexpected"),
            new SourceChangeSaveResult("different-import", false, complete.strings()),
            new SourceChangeSaveResult(IMPORT_ID, true, complete.strings()));

    for (SourceChangeSaveResult badResult : malformed) {
      org.mockito.Mockito.clearInvocations(sourceChangeBundleClient);
      var firstResult = receipt(SourceChangeItemStatus.APPLIED, "one");
      when(sourceChangeBundleClient.save(any())).thenReturn(firstResult, badResult);

      assertThatThrownBy(command::execute).isInstanceOf(CommandWithExitStatusException.class);

      verify(sourceChangeBundleClient, times(2)).save(any());
      JsonNode output = output(command);
      assertThat(output.path("bundles")).hasSize(2);
      assertThat(objectMapper.treeToValue(output.at("/bundles/0"), SourceChangeSaveResult.class))
          .isEqualTo(firstResult);
      assertThat(objectMapper.treeToValue(output.at("/bundles/1"), SourceChangeSaveResult.class))
          .isEqualTo(badResult);
      assertThat(output.path("error").asText()).contains("No further requests were sent");
    }
  }

  @Test
  void completeReceiptMembershipMayArriveInDifferentOrder() throws Exception {
    var command = saveCommand();
    ObjectNode collection = collection();
    ArrayNode bundles = (ArrayNode) collection.path("bundles");
    ((ArrayNode) bundles.get(0).path("strings")).add(bundles.get(1).path("strings").get(0));
    bundles.remove(1);
    Files.writeString(Path.of(command.inputParam), collection.toString());
    var response = receipt(SourceChangeItemStatus.PREVIEWED, "two", "one");
    when(sourceChangeBundleClient.save(any())).thenReturn(response);

    command.execute();

    assertThat(
            objectMapper.treeToValue(
                output(command).at("/bundles/0"), SourceChangeSaveResult.class))
        .isEqualTo(response);
    assertThat(output(command).has("error")).isFalse();
  }

  @Test
  void emptyCompletedExportIsAValidNoop() throws Exception {
    var command = saveCommand();
    ObjectNode collection = objectMapper.createObjectNode().put("importId", IMPORT_ID);
    collection.putArray("bundles");
    Files.writeString(Path.of(command.inputParam), collection.toString());

    command.execute();

    verifyNoInteractions(sourceChangeBundleClient);
    assertThat(output(command).path("bundles")).isEmpty();
  }

  private SourceChangeSearchExportCommand searchCommand() throws Exception {
    var command = new SourceChangeSearchExportCommand();
    command.sourceChangeBundleReader = new SourceChangeBundleReader(textUnitClient, commandHelper);
    configure(command);
    command.inputParam = temporary.resolve("search.json").toString();
    Files.writeString(
        Path.of(command.inputParam),
        """
{"find":"'","replacement":"’","search":{"repositoryIds":[1],"localeTags":["fr"],"limit":20,
  "assetTextUnitUsages":"screen","glossaryStatusFilter":"APPROVED","orderedByTextUnitId":true,
  "statusFilter":"NOT_ACCEPTED","textSearch":{"operator":"OR","predicates":[
    {"field":"stringId","searchType":"ILIKE","value":"screen%"},
    {"field":"source","searchType":"EXACT","value":"It's ready"}]}}}
""");
    return command;
  }

  private SourceChangeSaveCommand saveCommand() {
    var command = new SourceChangeSaveCommand();
    configure(command);
    command.inputParam = temporary.resolve("collection.json").toString();
    return command;
  }

  private void configure(SourceChangeBundleCommandSupport command) {
    command.sourceChangeBundleClient = sourceChangeBundleClient;
    command.objectMapper = objectMapper;
    command.outputParam = temporary.resolve("output.json").toString();
  }

  private SourceChangeBundle bundle(String itemId) {
    var source =
        new SourceChangeItem(
            itemId,
            1L,
            null,
            null,
            null,
            null,
            "It's ready",
            null,
            null,
            null,
            "It’s ready",
            List.of());
    return new SourceChangeBundle(IMPORT_ID, true, List.of(source));
  }

  private ObjectNode collection() {
    ObjectNode result =
        objectMapper.createObjectNode().put("importId", IMPORT_ID).put("dryRun", false);
    var bundles = result.putArray("bundles");
    bundles.add(objectMapper.<ObjectNode>valueToTree(bundle("one")));
    bundles.add(objectMapper.<ObjectNode>valueToTree(bundle("two")));
    return result;
  }

  private void writeCollection(SourceChangeSaveCommand command) throws Exception {
    Files.writeString(Path.of(command.inputParam), collection().toString());
  }

  private JsonNode output(SourceChangeBundleCommandSupport command) throws Exception {
    return objectMapper.readTree(Files.readString(Path.of(command.outputParam)));
  }

  private SourceChangeSaveResult receipt(SourceChangeItemStatus status, String... itemIds) {
    return new SourceChangeSaveResult(
        IMPORT_ID,
        status == SourceChangeItemStatus.PREVIEWED,
        Arrays.stream(itemIds)
            .map(id -> new SourceChangeItemResult(id, 1L, 2L, status, List.of(), null))
            .toList());
  }
}
