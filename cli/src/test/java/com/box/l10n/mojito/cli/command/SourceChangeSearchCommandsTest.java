package com.box.l10n.mojito.cli.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.beust.jcommander.JCommander;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.client.SourceChangeBundleClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.web.client.ResourceAccessException;

class SourceChangeSearchCommandsTest {
  @TempDir Path temporary;
  private final ObjectMapper mapper = new ObjectMapper();
  private final SourceChangeBundleClient client = mock(SourceChangeBundleClient.class);
  private static final String IMPORT_ID = "27d72955-8375-4c99-bf4a-5c9bb0997c1a";

  @Test
  void followsEveryPageIncludingEmptyBundlesAndPreservesTheScope() throws Exception {
    var command = searchCommand();
    JCommander commander = new JCommander();
    commander.addCommand(command);
    commander.parse(
        "source-change-search-export", "-i", command.inputParam, "-o", command.outputParam);
    JsonNode first = page("one", "second", 100, 99);
    JsonNode second = page(null, "third", 100, 100);
    JsonNode last = page("two", null, 3, 2);
    when(client.searchExport(any())).thenReturn(first, second, last);

    command.execute();

    var calls = ArgumentCaptor.forClass(JsonNode.class);
    verify(client, times(3)).searchExport(calls.capture());
    assertThat(calls.getAllValues().get(0).has("cursor")).isFalse();
    assertThat(calls.getAllValues().get(1).path("cursor").asText()).isEqualTo("second");
    assertThat(calls.getAllValues().get(2).path("cursor").asText()).isEqualTo("third");
    assertThat(calls.getAllValues().get(2).path("importId").asText()).isEqualTo(IMPORT_ID);
    assertThat(calls.getAllValues().get(2).path("search"))
        .isEqualTo(calls.getAllValues().get(0).path("search"));
    JsonNode output = output(command);
    assertThat(output.path("bundles")).hasSize(2);
    assertThat(output.at("/bundles/0")).isEqualTo(first.path("bundle"));
    assertThat(output.at("/bundles/1")).isEqualTo(last.path("bundle"));
    assertThat(output.path("scannedSources").asInt()).isEqualTo(203);
    assertThat(output.path("unchangedSources").asInt()).isEqualTo(201);
    assertThat(output.path("changedSources").asInt()).isEqualTo(2);
  }

  @Test
  void rejectsMissingPaginationStateRatherThanSilentlyTruncating() throws Exception {
    var command = searchCommand();
    ObjectNode malformed = page("one", null, 1, 0);
    malformed.remove("nextCursor");
    when(client.searchExport(any())).thenReturn(malformed);

    assertThatThrownBy(command::execute).isInstanceOf(CommandException.class);
    assertThat(Path.of(command.outputParam)).doesNotExist();
  }

  @Test
  void rejectsRepeatedCursorEvenWhenPagesContainNoChanges() throws Exception {
    var command = searchCommand();
    when(client.searchExport(any())).thenReturn(page(null, "repeat", 100, 100));

    assertThatThrownBy(command::execute).hasMessageContaining("repeated a cursor");
    verify(client, times(2)).searchExport(any());
    assertThat(Path.of(command.outputParam)).doesNotExist();
  }

  @Test
  void rejectsChangedImportIdAndDuplicateSourceItems() throws Exception {
    var command = searchCommand();
    ObjectNode changed = page("two", null, 1, 0);
    ((ObjectNode) changed.path("bundle")).put("importId", "different");
    when(client.searchExport(any())).thenReturn(page("one", "next", 1, 0), changed);
    assertThatThrownBy(command::execute).hasMessageContaining("inconsistent bundle");

    when(client.searchExport(any())).thenReturn(page("one", "next", 1, 0), page("one", null, 1, 0));
    assertThatThrownBy(command::execute).hasMessageContaining("duplicate item IDs");
  }

  @Test
  void doesNotResumeAnExportThatWouldLoseEarlierPages() throws Exception {
    var command = searchCommand();
    Files.writeString(Path.of(command.inputParam), "{\"cursor\":\"later-page\"}");

    assertThatThrownBy(command::execute).hasMessageContaining("entire search");
    verifyNoInteractions(client);
  }

  @Test
  void previewsEveryBundleEvenWhenFileRequestsApplyAndDoesNotFinalizeReview() throws Exception {
    var command = saveCommand();
    writeCollection(command, true);
    when(client.save(any())).thenReturn(receipt("one", "PREVIEWED"), receipt("two", "PREVIEWED"));

    command.execute();

    var sent = ArgumentCaptor.forClass(JsonNode.class);
    verify(client, times(2)).save(sent.capture());
    for (JsonNode request : sent.getAllValues()) {
      assertThat(request.path("dryRun").asBoolean()).isTrue();
      assertThat(request.path("reviewProject").isNull()).isTrue();
    }
    verify(client, never()).finalizeReview(any());
    assertThat(output(command).at("/reviewProject/status").asText()).isEqualTo("PREVIEWED");
  }

  @Test
  void appliesAllPagesThenFinalizesCompleteMembershipOnce() throws Exception {
    var command = saveCommand();
    command.applyParam = true;
    writeCollection(command, true);
    when(client.save(any())).thenReturn(receipt("one", "APPLIED"), receipt("two", "REPLAYED"));
    when(client.finalizeReview(any()))
        .thenReturn(mapper.readTree("{\"status\":\"CREATED\",\"projectIds\":[7,8]}"));

    command.execute();

    var sent = ArgumentCaptor.forClass(JsonNode.class);
    var order = org.mockito.Mockito.inOrder(client);
    order.verify(client, times(2)).save(any());
    order.verify(client).finalizeReview(sent.capture());
    assertThat(sent.getValue().path("itemIds")).isEqualTo(mapper.readTree("[\"one\",\"two\"]"));
    assertThat(sent.getValue().path("dryRun").asBoolean()).isFalse();
    assertThat(sent.getValue().path("importId").asText()).isEqualTo(IMPORT_ID);
    assertThat(output(command).at("/reviewProject/projectIds")).isEqualTo(mapper.readTree("[7,8]"));
  }

  @Test
  void sourceConflictsKeepAllReceiptsAndDeferReview() throws Exception {
    var command = saveCommand();
    command.applyParam = true;
    writeCollection(command, true);
    when(client.save(any())).thenReturn(receipt("one", "APPLIED"), receipt("two", "CONFLICT"));

    assertThatThrownBy(command::execute).isInstanceOf(CommandWithExitStatusException.class);

    verify(client, never()).finalizeReview(any());
    assertThat(output(command).path("bundles")).hasSize(2);
    assertThat(output(command).at("/reviewProject/status").asText()).isEqualTo("SKIPPED");
  }

  @Test
  void uncertainPageFailurePreservesEarlierReceiptsForRetry() throws Exception {
    var command = saveCommand();
    command.applyParam = true;
    writeCollection(command, true);
    when(client.save(any()))
        .thenReturn(receipt("one", "APPLIED"))
        .thenThrow(new ResourceAccessException("timeout"));

    assertThatThrownBy(command::execute).isInstanceOf(CommandWithExitStatusException.class);

    JsonNode output = output(command);
    assertThat(output.at("/bundles/0/strings/0/status").asText()).isEqualTo("APPLIED");
    assertThat(output.path("error").asText()).contains("retry the same collection");
    verify(client, never()).finalizeReview(any());
  }

  @Test
  void finalReviewFailureKeepsSourceReceiptsAndSuccessfulProjectIds() throws Exception {
    var command = saveCommand();
    command.applyParam = true;
    writeCollection(command, true);
    when(client.save(any())).thenReturn(receipt("one", "APPLIED"), receipt("two", "APPLIED"));
    when(client.finalizeReview(any()))
        .thenReturn(mapper.readTree("{\"status\":\"FAILED\",\"projectIds\":[7]}"));

    assertThatThrownBy(command::execute).isInstanceOf(CommandWithExitStatusException.class);

    assertThat(output(command).path("bundles")).hasSize(2);
    assertThat(output(command).at("/reviewProject/projectIds/0").asInt()).isEqualTo(7);
  }

  @Test
  void validatesEveryPageBeforeApplyingTheFirst() throws Exception {
    var command = saveCommand();
    command.applyParam = true;
    ObjectNode collection = collection(false);
    ((ObjectNode) collection.at("/bundles/1")).put("importId", "different");
    Files.writeString(Path.of(command.inputParam), collection.toString());

    assertThatThrownBy(command::execute).isInstanceOf(CommandException.class);
    verifyNoInteractions(client);
  }

  @Test
  void acceptsWorkbenchRetryManifestAndStillRequiresExplicitApply() throws Exception {
    var command = saveCommand();
    ObjectNode collection = collection(true);
    collection.put("format", "source-change-batch-v1");
    collection.put("find", "'").put("replacement", "’");
    collection.putObject("search").putArray("repositoryIds").add(1);
    collection.putArray("itemIds").add("one").add("two");
    for (JsonNode bundle : collection.path("bundles")) ((ObjectNode) bundle).put("dryRun", false);
    Files.writeString(Path.of(command.inputParam), collection.toString());
    when(client.save(any())).thenReturn(receipt("one", "PREVIEWED"), receipt("two", "PREVIEWED"));

    command.execute();

    var requests = ArgumentCaptor.forClass(JsonNode.class);
    verify(client, times(2)).save(requests.capture());
    assertThat(requests.getAllValues()).allMatch(request -> request.path("dryRun").asBoolean());
    verify(client, never()).finalizeReview(any());
  }

  @Test
  void rejectsIncompleteWorkbenchRetryManifestBeforeAnyWrites() throws Exception {
    var command = saveCommand();
    command.applyParam = true;
    ObjectNode collection = collection(true);
    collection.putArray("itemIds").add("one").add("two").add("missing");
    Files.writeString(Path.of(command.inputParam), collection.toString());

    assertThatThrownBy(command::execute)
        .hasMessageContaining("must match all bundled source items");
    verifyNoInteractions(client);
  }

  @Test
  void mismatchedPageReceiptsStopBeforeFurtherWritesAndRetainPartialResults() throws Exception {
    var command = saveCommand();
    command.applyParam = true;
    ObjectNode collection = collection(true);
    ArrayNode bundles = (ArrayNode) collection.path("bundles");
    ((ArrayNode) bundles.get(1).path("strings")).addObject().put("itemId", "three");
    bundles.add(page("four", null, 1, 0).path("bundle"));
    Files.writeString(Path.of(command.inputParam), collection.toString());
    ObjectNode complete = receipt("two", "APPLIED");
    ((ArrayNode) complete.path("strings"))
        .addObject()
        .put("itemId", "three")
        .put("status", "APPLIED");
    var malformed = new ArrayList<JsonNode>();
    ObjectNode missing = complete.deepCopy();
    ((ArrayNode) missing.path("strings")).remove(1);
    malformed.add(missing);
    ObjectNode duplicate = complete.deepCopy();
    ((ObjectNode) duplicate.at("/strings/1")).put("itemId", "two");
    malformed.add(duplicate);
    ObjectNode unexpected = complete.deepCopy();
    ((ObjectNode) unexpected.at("/strings/1")).put("itemId", "unexpected");
    malformed.add(unexpected);
    malformed.add(complete.deepCopy().put("importId", "different-import"));
    malformed.add(complete.deepCopy().put("dryRun", true));
    ObjectNode omittedMode = complete.deepCopy();
    omittedMode.remove("dryRun");
    malformed.add(omittedMode);

    for (JsonNode badResult : malformed) {
      org.mockito.Mockito.clearInvocations(client);
      JsonNode firstResult = receipt("one", "APPLIED");
      when(client.save(any())).thenReturn(firstResult, badResult);

      assertThatThrownBy(command::execute).isInstanceOf(CommandWithExitStatusException.class);

      verify(client, times(2)).save(any());
      verify(client, never()).finalizeReview(any());
      JsonNode output = output(command);
      assertThat(output.path("bundles")).hasSize(2);
      assertThat(output.at("/bundles/0")).isEqualTo(firstResult);
      assertThat(output.at("/bundles/1")).isEqualTo(badResult);
      assertThat(output.path("error").asText()).contains("No further requests were sent");
    }
  }

  @Test
  void completeReceiptMembershipMayArriveInDifferentOrder() throws Exception {
    var command = saveCommand();
    ObjectNode collection = collection(false);
    ArrayNode bundles = (ArrayNode) collection.path("bundles");
    ((ArrayNode) bundles.get(0).path("strings")).add(bundles.get(1).path("strings").get(0));
    bundles.remove(1);
    Files.writeString(Path.of(command.inputParam), collection.toString());
    ObjectNode response = receipt("two", "PREVIEWED");
    ((ArrayNode) response.path("strings"))
        .addObject()
        .put("itemId", "one")
        .put("status", "PREVIEWED");
    when(client.save(any())).thenReturn(response);

    command.execute();

    assertThat(output(command).at("/bundles/0")).isEqualTo(response);
    assertThat(output(command).has("error")).isFalse();
  }

  @Test
  void emptyCompletedExportIsAValidNoop() throws Exception {
    var command = saveCommand();
    ObjectNode collection = mapper.createObjectNode().put("importId", IMPORT_ID);
    collection.putArray("bundles");
    Files.writeString(Path.of(command.inputParam), collection.toString());

    command.execute();

    verifyNoInteractions(client);
    assertThat(output(command).path("bundles")).isEmpty();
  }

  private SourceChangeSearchExportCommand searchCommand() throws Exception {
    var command = new SourceChangeSearchExportCommand();
    configure(command);
    command.inputParam = temporary.resolve("search.json").toString();
    Files.writeString(
        Path.of(command.inputParam),
        """
        {"search":{"repositoryIds":[1],"localeTags":["fr"],"limit":20},"find":"'","replacement":"’"}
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
    command.sourceChangeBundleClient = client;
    command.objectMapper = mapper;
    command.outputParam = temporary.resolve("output.json").toString();
  }

  private ObjectNode page(String itemId, String cursor, int scanned, int unchanged) {
    ObjectNode result = mapper.createObjectNode();
    ObjectNode bundle = result.putObject("bundle");
    bundle.put("importId", IMPORT_ID).put("dryRun", true).putNull("reviewProject");
    var strings = bundle.putArray("strings");
    if (itemId != null)
      strings
          .addObject()
          .put("itemId", itemId)
          .put("source", "It's ready")
          .put("newSource", "It’s ready");
    if (cursor == null) result.putNull("nextCursor");
    else result.put("nextCursor", cursor);
    return result.put("scannedSources", scanned).put("unchangedSources", unchanged);
  }

  private ObjectNode collection(boolean review) {
    ObjectNode result = mapper.createObjectNode().put("importId", IMPORT_ID).put("dryRun", false);
    var bundles = result.putArray("bundles");
    bundles.add(page("one", null, 1, 0).path("bundle"));
    bundles.add(page("two", null, 1, 0).path("bundle"));
    if (review) result.putObject("reviewProject").put("name", "Punctuation review");
    return result;
  }

  private void writeCollection(SourceChangeSaveCommand command, boolean review) throws Exception {
    Files.writeString(Path.of(command.inputParam), collection(review).toString());
  }

  private JsonNode output(SourceChangeBundleCommandSupport command) throws Exception {
    return mapper.readTree(Files.readString(Path.of(command.outputParam)));
  }

  private ObjectNode receipt(String itemId, String status) throws Exception {
    return (ObjectNode)
        mapper.readTree(
            """
        {"importId":"%s","dryRun":%s,"strings":[{"itemId":"%s","status":"%s"}],"reviewProject":{"status":"NONE"}}
        """
                .formatted(IMPORT_ID, status.equals("PREVIEWED"), itemId, status));
  }
}
