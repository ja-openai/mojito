package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.service.security.user.UserService;
import java.util.List;
import java.util.Optional;
import org.junit.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

public class SourceChangeServiceTest {
  private final SourceChangeExportService exports = mock(SourceChangeExportService.class);
  private final SourceChangeTransactionService transactions =
      mock(SourceChangeTransactionService.class);
  private final SourceChangeReviewService reviews = mock(SourceChangeReviewService.class);
  private final UserService users = mock(UserService.class);
  private final SourceChangeService service =
      new SourceChangeService(exports, transactions, reviews, users);
  private final User operator = new User();
  private final String importId = "b049b602-a044-4a20-9b1c-b581d1e3ea64";

  private void authorize() {
    operator.setId(7L);
    operator.setEnabled(true);
    when(users.isCurrentUserAdmin()).thenReturn(true);
    when(users.getCurrentUser()).thenReturn(Optional.of(operator));
    when(reviews.create(anyString(), any(), anyList(), eq(operator), anyBoolean()))
        .thenReturn(new ReviewResult("NONE", List.of(), null));
  }

  private SourceBundle source(long id) {
    return new SourceBundle(
        "source:" + id,
        id,
        2L,
        "messages.json",
        "example-project",
        "garden.ready",
        "It's ready",
        null,
        null,
        null,
        "It’s ready",
        List.of());
  }

  @Test
  public void enabledAdminRequiredBeforeAnyExportOrSaveWork() {
    assertThatThrownBy(() -> service.export(new ExportRequest(List.of(1L), null)))
        .isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> service.save(null)).isInstanceOf(AccessDeniedException.class);
    authorize();
    operator.setEnabled(false);
    assertThatThrownBy(() -> service.export(new ExportRequest(List.of(1L), null)))
        .isInstanceOf(AccessDeniedException.class);
    verifyNoInteractions(exports, transactions, reviews);
  }

  @Test
  public void omittedDryRunPreviewsAndExplicitFalseApplies() {
    authorize();
    SourceBundle source = source(1L);
    when(transactions.preview(importId, source, operator))
        .thenReturn(
            new SourceResult(source.itemId(), 1L, null, ItemStatus.PREVIEWED, List.of(), null));
    assertThat(service.save(new ImportRequest(importId, null, List.of(source), null)).dryRun())
        .isTrue();
    verify(transactions).preview(importId, source, operator);
    when(transactions.save(importId, source, operator))
        .thenReturn(
            new SourceResult(source.itemId(), 1L, 11L, ItemStatus.APPLIED, List.of(), null));
    service.save(new ImportRequest(importId, false, List.of(source), null));
    verify(transactions).save(importId, source, operator);
  }

  @Test
  public void conflictsDoNotUndoEarlierSuccessOrPreventLaterSources() {
    authorize();
    var first = source(1L);
    var second = source(2L);
    var third = source(3L);
    when(transactions.save(importId, first, operator))
        .thenReturn(new SourceResult(first.itemId(), 1L, 11L, ItemStatus.APPLIED, List.of(), null));
    when(transactions.save(importId, second, operator))
        .thenThrow(new DataIntegrityViolationException("synthetic collision"));
    when(transactions.save(importId, third, operator))
        .thenReturn(new SourceResult(third.itemId(), 3L, 13L, ItemStatus.APPLIED, List.of(), null));
    var result =
        service.save(new ImportRequest(importId, false, List.of(first, second, third), null));
    assertThat(result.strings())
        .extracting(SourceResult::status)
        .containsExactly(ItemStatus.APPLIED, ItemStatus.CONFLICT, ItemStatus.APPLIED);
    verify(reviews).create(importId, null, result.strings(), operator, false);
  }

  @Test
  public void rawPersistenceFailureStillReturnsSuccessfulItemsAndContinues() {
    authorize();
    var first = source(1L);
    var second = source(2L);
    var third = source(3L);
    when(transactions.save(importId, first, operator))
        .thenReturn(new SourceResult(first.itemId(), 1L, 11L, ItemStatus.APPLIED, List.of(), null));
    when(transactions.save(importId, second, operator))
        .thenThrow(
            new jakarta.persistence.EntityNotFoundException("synthetic concurrent deletion"));
    when(transactions.save(importId, third, operator))
        .thenReturn(new SourceResult(third.itemId(), 3L, 13L, ItemStatus.APPLIED, List.of(), null));
    var result =
        service.save(new ImportRequest(importId, false, List.of(first, second, third), null));
    assertThat(result.strings())
        .extracting(SourceResult::status)
        .containsExactly(ItemStatus.APPLIED, ItemStatus.CONFLICT, ItemStatus.APPLIED);
  }

  @Test
  public void competingIdenticalApplyReplaysCommittedReceiptAfterRollback() {
    authorize();
    var source = source(1L);
    var replay = new SourceResult(source.itemId(), 1L, 11L, ItemStatus.REPLAYED, List.of(), null);
    when(transactions.save(importId, source, operator))
        .thenThrow(new DataIntegrityViolationException("synthetic receipt collision"));
    when(transactions.replayCommitted(importId, source, operator)).thenReturn(replay);
    var result = service.save(new ImportRequest(importId, false, List.of(source), null));
    assertThat(result.strings()).containsExactly(replay);
    var order = inOrder(transactions);
    order.verify(transactions).save(importId, source, operator);
    order.verify(transactions).replayCommitted(importId, source, operator);
  }

  @Test
  public void competingChangedPayloadCannotReplayOrOverwriteWinner() {
    authorize();
    var source = source(1L);
    when(transactions.save(importId, source, operator))
        .thenThrow(new DataIntegrityViolationException("synthetic receipt collision"));
    when(transactions.replayCommitted(importId, source, operator))
        .thenThrow(
            new ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, "Import item payload changed"));
    var result = service.save(new ImportRequest(importId, false, List.of(source), null));
    assertThat(result.strings().getFirst().status()).isEqualTo(ItemStatus.CONFLICT);
    verify(transactions, times(1)).save(importId, source, operator);
  }

  @Test
  public void reviewFailureIsSeparateFromCommittedSourceResults() {
    authorize();
    var source = source(1L);
    when(transactions.save(importId, source, operator))
        .thenReturn(
            new SourceResult(source.itemId(), 1L, 11L, ItemStatus.APPLIED, List.of(), null));
    when(reviews.create(anyString(), any(), anyList(), eq(operator), eq(false)))
        .thenThrow(new IllegalStateException("synthetic failure"));
    var result = service.save(new ImportRequest(importId, false, List.of(source), null));
    assertThat(result.strings().getFirst().status()).isEqualTo(ItemStatus.APPLIED);
    assertThat(result.reviewProject().status()).isEqualTo("FAILED");
  }

  @Test
  public void malformedDestinationFingerprintFailsBeforePreviewOrWrites() {
    authorize();
    var f = new SourceChangeTransactionServiceTest.Fixture();
    for (String fingerprint : List.of("", "a".repeat(63), "a".repeat(65), "z".repeat(64))) {
      var source =
          f.destinationPolicy(f.bundle(), ExistingTranslationPolicy.OVERWRITE, fingerprint);
      assertThatThrownBy(
              () -> service.save(new ImportRequest(importId, true, List.of(source), null)))
          .isInstanceOf(ResponseStatusException.class);
    }
    verifyNoInteractions(transactions, reviews);
  }

  @Test
  public void malformedEnvelopeDuplicateItemsAndUnknownReviewLocalesFailBeforeWrites() {
    authorize();
    var source = source(1L);
    for (ImportRequest request :
        List.of(
            new ImportRequest("invalid", false, List.of(source), null),
            new ImportRequest(importId, false, List.of(source, source), null),
            new ImportRequest(
                importId,
                false,
                List.of(source),
                new ReviewProjectOptions("Example", List.of("zz"), null, null, false)),
            new ImportRequest(
                importId,
                false,
                List.of(
                    new SourceBundle(
                        "review:fr",
                        1L,
                        2L,
                        "messages.json",
                        "example-project",
                        "key",
                        "old",
                        null,
                        null,
                        null,
                        "new",
                        List.of())),
                null))) {
      assertThatThrownBy(() -> service.save(request)).isInstanceOf(ResponseStatusException.class);
    }
    verifyNoInteractions(transactions, reviews);
  }
}
