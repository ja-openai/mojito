package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.SourceChangeReceipt;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeReviewFinalizeService.FinalizeReviewRequest;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

public class SourceChangeReviewFinalizeServiceTest {
  private static final String IMPORT = "00000000-0000-0000-0000-000000000001";
  private final SourceChangeService authorization = mock(SourceChangeService.class);
  private final SourceChangeReceiptRepository receipts = mock(SourceChangeReceiptRepository.class);
  private final SourceChangeReviewService reviews = mock(SourceChangeReviewService.class);
  private final SourceChangeJson json =
      new SourceChangeJson(ObjectMapper.withNoFailOnUnknownProperties());
  private final SourceChangeReviewFinalizeService service =
      new SourceChangeReviewFinalizeService(authorization, receipts, json, reviews);
  private final ReviewProjectOptions options =
      new ReviewProjectOptions("Source correction", null, null, null, false);
  private final User operator = new User();

  @Before
  public void setup() {
    operator.setId(7L);
    when(authorization.requireCurrentAdmin()).thenReturn(operator);
  }

  @Test
  public void combinesAllPagesUsingTrustedReceiptsAndBoundedReads() {
    var ids = IntStream.rangeClosed(1, 205).mapToObj(i -> "source:" + i).toList();
    when(receipts.countByImportIdAndItemIdNotStartingWith(IMPORT, "review:")).thenReturn(205L);
    when(receipts.findByImportIdAndItemIdIn(eq(IMPORT), anyList()))
        .thenAnswer(
            invocation -> {
              List<String> requested = invocation.getArgument(1);
              assertThat(requested.size()).isLessThanOrEqualTo(100);
              return requested.stream().map(id -> receipt(id, 7L)).toList();
            });
    var result = new ReviewResult("CREATED", List.of(42L), null);
    when(reviews.create(eq(IMPORT), eq(options), anyList(), eq(operator), eq(false)))
        .thenReturn(result);

    assertThat(service.finalizeReview(new FinalizeReviewRequest(IMPORT, ids, options, false)))
        .isEqualTo(result);
    var captured = ArgumentCaptor.forClass(List.class);
    verify(reviews).create(eq(IMPORT), eq(options), captured.capture(), eq(operator), eq(false));
    assertThat(captured.getValue()).hasSize(205);
    verify(receipts, times(3)).findByImportIdAndItemIdIn(eq(IMPORT), anyList());
  }

  @Test
  public void defaultsToPreviewAndCanReplayTheSameReviewRequest() {
    ready();
    var request = new FinalizeReviewRequest(IMPORT, List.of("source:1"), options, null);
    service.finalizeReview(request);
    verify(reviews).create(eq(IMPORT), eq(options), anyList(), eq(operator), eq(true));
    service.finalizeReview(new FinalizeReviewRequest(IMPORT, request.itemIds(), options, false));
    service.finalizeReview(new FinalizeReviewRequest(IMPORT, request.itemIds(), options, false));
    verify(reviews, times(2)).create(eq(IMPORT), eq(options), anyList(), eq(operator), eq(false));
  }

  @Test
  public void refusesPartialOrSubstitutedMembership() {
    when(receipts.countByImportIdAndItemIdNotStartingWith(IMPORT, "review:")).thenReturn(1L);
    assertThatThrownBy(
            () ->
                service.finalizeReview(
                    new FinalizeReviewRequest(
                        IMPORT, List.of("source:1", "source:2"), options, false)))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("409");
    when(receipts.findByImportIdAndItemIdIn(eq(IMPORT), anyList())).thenReturn(List.of());
    assertThatThrownBy(
            () ->
                service.finalizeReview(
                    new FinalizeReviewRequest(IMPORT, List.of("different"), options, false)))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("409");
    verifyNoInteractions(reviews);
  }

  @Test
  public void refusesAnotherOperatorsImport() {
    ready();
    when(receipts.findByImportIdAndItemIdIn(eq(IMPORT), anyList()))
        .thenReturn(List.of(receipt("source:1", 8L)));
    assertThatThrownBy(
            () ->
                service.finalizeReview(
                    new FinalizeReviewRequest(IMPORT, List.of("source:1"), options, false)))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("different administrator");
    verifyNoInteractions(reviews);
  }

  @Test
  public void refusesReviewLocalesOutsideSavedTranslations() {
    ready();
    var unknownLocale =
        new ReviewProjectOptions("Source correction", List.of("fr"), null, null, false);
    assertThatThrownBy(
            () ->
                service.finalizeReview(
                    new FinalizeReviewRequest(IMPORT, List.of("source:1"), unknownLocale, false)))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("Review locales must be present");
    verifyNoInteractions(reviews);
  }

  @Test
  public void validatesBeforeReadingReceiptsAndAuthorizesBeforeValidation() {
    for (var ids :
        List.of(List.<String>of(), List.of("source:1", "source:1"), List.of("review:fr"))) {
      assertThatThrownBy(
              () -> service.finalizeReview(new FinalizeReviewRequest(IMPORT, ids, options, false)))
          .isInstanceOf(ResponseStatusException.class)
          .hasMessageContaining("400");
    }
    verifyNoInteractions(receipts, reviews);
    when(authorization.requireCurrentAdmin())
        .thenThrow(new AccessDeniedException("Admin role required"));
    assertThatThrownBy(() -> service.finalizeReview(null))
        .isInstanceOf(AccessDeniedException.class);
    verifyNoInteractions(receipts, reviews);
  }

  private void ready() {
    when(receipts.countByImportIdAndItemIdNotStartingWith(IMPORT, "review:")).thenReturn(1L);
    when(receipts.findByImportIdAndItemIdIn(eq(IMPORT), anyList()))
        .thenReturn(List.of(receipt("source:1", 7L)));
  }

  private SourceChangeReceipt receipt(String item, Long owner) {
    return new SourceChangeReceipt(
        IMPORT,
        item,
        "hash",
        json.write(new SourceResult(item, 1L, 11L, ItemStatus.APPLIED, List.of(), null)),
        owner);
  }
}
