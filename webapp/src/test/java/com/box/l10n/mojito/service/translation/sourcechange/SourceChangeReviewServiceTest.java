package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.TMTextUnitVariant.Status;
import com.box.l10n.mojito.entity.security.user.User;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.Test;

public class SourceChangeReviewServiceTest {
  private final SourceChangeReviewTransactionService transactions =
      mock(SourceChangeReviewTransactionService.class);
  private final SourceChangeReviewService service = new SourceChangeReviewService(transactions);
  private final User operator = new User();
  private final ReviewProjectOptions options =
      new ReviewProjectOptions(
          "Source correction",
          List.of("fr", "de"),
          null,
          ZonedDateTime.parse("2030-01-01T12:00:00Z"),
          false);

  @Test
  public void previewDoesNotCreateProjects() {
    assertThat(
            service
                .create("import", options, List.of(source(ItemStatus.PREVIEWED)), operator, true)
                .status())
        .isEqualTo("PREVIEWED");
    verifyNoInteractions(transactions);
  }

  @Test
  public void excludesSkippedPairsAndPreservesPartialReviewSuccess() {
    when(transactions.create(eq("import"), eq("fr"), eq(options), anyList(), eq(operator)))
        .thenReturn(List.of(9L));
    when(transactions.create(eq("import"), eq("de"), eq(options), anyList(), eq(operator)))
        .thenThrow(new IllegalStateException("Translation changed"));
    when(transactions.replayAfterFailure(
            eq("import"), eq("de"), eq(options), anyList(), eq(operator)))
        .thenReturn(null);
    var result =
        service.create("import", options, List.of(source(ItemStatus.APPLIED)), operator, false);
    assertThat(result.status()).isEqualTo("FAILED");
    assertThat(result.projectIds()).containsExactly(9L);
    assertThat(result.error()).contains("de: Translation changed");
    verify(transactions)
        .create("import", "fr", options, List.of(target("fr", Decision.REUSE)), operator);
    verify(transactions)
        .create("import", "de", options, List.of(target("de", Decision.REPLACE)), operator);
    verify(transactions)
        .replayAfterFailure(
            "import", "de", options, List.of(target("de", Decision.REPLACE)), operator);
    verifyNoMoreInteractions(transactions);
  }

  @Test
  public void concurrentWinnerIsReplayedAfterTheLosingCreateReturnsFailure() {
    when(transactions.create(eq("import"), anyString(), eq(options), anyList(), eq(operator)))
        .thenThrow(
            new org.springframework.dao.DataIntegrityViolationException("duplicate receipt"));
    when(transactions.replayAfterFailure(
            eq("import"), eq("de"), eq(options), anyList(), eq(operator)))
        .thenReturn(List.of(8L));
    when(transactions.replayAfterFailure(
            eq("import"), eq("fr"), eq(options), anyList(), eq(operator)))
        .thenReturn(List.of(9L));
    var result =
        service.create("import", options, List.of(source(ItemStatus.APPLIED)), operator, false);
    assertThat(result.status()).isEqualTo("CREATED");
    assertThat(result.projectIds()).containsExactly(8L, 9L);
    var order = inOrder(transactions);
    order
        .verify(transactions)
        .create("import", "de", options, List.of(target("de", Decision.REPLACE)), operator);
    order
        .verify(transactions)
        .replayAfterFailure(
            "import", "de", options, List.of(target("de", Decision.REPLACE)), operator);
  }

  @Test
  public void partialSourceFailureDefersReviewSoRetryCanCreateCompleteMembership() {
    var result =
        service.create(
            "import",
            options,
            List.of(
                source(ItemStatus.APPLIED),
                new SourceResult("failed", 2L, null, ItemStatus.CONFLICT, List.of(), "changed")),
            operator,
            false);
    assertThat(result.status()).isEqualTo("FAILED");
    assertThat(result.error()).contains("every source succeeds");
    verifyNoInteractions(transactions);
  }

  @Test
  public void missingOptionsAndInvalidOptionsNeverWrite() {
    assertThat(service.create("import", null, List.of(), operator, false).status())
        .isEqualTo("NONE");
    var invalid = new ReviewProjectOptions("", null, null, null, false);
    assertThat(
            service
                .create("import", invalid, List.of(source(ItemStatus.APPLIED)), operator, false)
                .status())
        .isEqualTo("FAILED");
    assertThat(service.create("import", options, List.of(), operator, false).status())
        .isEqualTo("SKIPPED");
    verifyNoInteractions(transactions);
  }

  private SourceResult source(ItemStatus status) {
    return new SourceResult(
        "source:1",
        1L,
        11L,
        status,
        List.of(
            target("fr", Decision.REUSE),
            target("de", Decision.REPLACE),
            target("it", Decision.SKIP)),
        null);
  }

  private TranslationResult target(String locale, Decision decision) {
    return new TranslationResult(
        2L, locale, 11L, 21L, decision, "Example target", Status.REVIEW_NEEDED, false);
  }
}
