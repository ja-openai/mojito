package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Finalizes review once all pages of a source-change import have committed successfully. */
@Service
public class SourceChangeReviewFinalizeService {
  public static final int MAX_REVIEW_ITEMS = 10_000;
  private final SourceChangeService service;
  private final SourceChangeReceiptRepository receipts;
  private final SourceChangeJson json;
  private final SourceChangeReviewService reviews;

  public record FinalizeReviewRequest(
      String importId, List<String> itemIds, ReviewProjectOptions reviewProject, Boolean dryRun) {}

  public SourceChangeReviewFinalizeService(
      SourceChangeService service,
      SourceChangeReceiptRepository receipts,
      SourceChangeJson json,
      SourceChangeReviewService reviews) {
    this.service = service;
    this.receipts = receipts;
    this.json = json;
    this.reviews = reviews;
  }

  public ReviewResult finalizeReview(FinalizeReviewRequest request) {
    var operator = service.requireCurrentAdmin();
    validate(request);
    if (receipts.countByImportIdAndItemIdNotStartingWith(request.importId(), "review:")
        != request.itemIds().size()) {
      throw conflict(
          "Review requires every selected source to have a successful receipt; finish or retry the import first");
    }
    var sources = new ArrayList<SourceResult>();
    var found = new HashSet<String>();
    // Bound database IN lists even when an import spans many save requests.
    for (int start = 0; start < request.itemIds().size(); start += 100) {
      var ids = request.itemIds().subList(start, Math.min(start + 100, request.itemIds().size()));
      for (var receipt : receipts.findByImportIdAndItemIdIn(request.importId(), ids)) {
        if (!Objects.equals(receipt.getOperatorUserId(), operator.getId())) {
          throw conflict("This import belongs to a different administrator");
        }
        var result = json.read(receipt.getResultJson(), SourceResult.class);
        if (!Objects.equals(result.itemId(), receipt.getItemId())
            || result.status() != ItemStatus.APPLIED
            || result.newTmTextUnitId() == null
            || result.translations() == null) {
          throw conflict("A source receipt is not a successful apply result");
        }
        found.add(receipt.getItemId());
        sources.add(result);
      }
    }
    if (!found.equals(new HashSet<>(request.itemIds()))) {
      throw conflict("Review membership does not match the saved source items");
    }
    var requestedLocales = request.reviewProject().locales();
    if (requestedLocales != null) {
      var availableLocales =
          sources.stream()
              .flatMap(source -> source.translations().stream())
              .map(TranslationResult::locale)
              .collect(java.util.stream.Collectors.toSet());
      if (!availableLocales.containsAll(requestedLocales)) {
        throw invalid("Review locales must be present in the saved source items");
      }
    }
    return reviews.create(
        request.importId(),
        request.reviewProject(),
        sources,
        operator,
        !Boolean.FALSE.equals(request.dryRun()));
  }

  private static void validate(FinalizeReviewRequest request) {
    if (request == null || request.importId() == null) throw invalid("importId is required");
    try {
      if (!UUID.fromString(request.importId()).toString().equals(request.importId()))
        throw invalid("importId must be a canonical UUID");
    } catch (IllegalArgumentException failure) {
      throw invalid("importId must be a canonical UUID");
    }
    if (request.itemIds() == null
        || request.itemIds().isEmpty()
        || request.itemIds().size() > MAX_REVIEW_ITEMS) {
      throw invalid("Review supports 1 to " + MAX_REVIEW_ITEMS + " saved source items");
    }
    var seen = new HashSet<String>();
    for (String id : request.itemIds()) {
      if (id == null
          || !id.matches("[A-Za-z0-9][A-Za-z0-9:_.-]{0,127}")
          || id.startsWith("review:")
          || !seen.add(id)) {
        throw invalid("itemIds must contain unique source item IDs");
      }
    }
    var options = request.reviewProject();
    if (options == null
        || options.name() == null
        || options.name().isBlank()
        || options.name().length() > 255) throw invalid("Review project name is required");
    validateLocales(options.locales());
    if (options.teamId() != null) positive(options.teamId(), "teamId");
  }
}
