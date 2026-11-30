package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;

import com.box.l10n.mojito.entity.security.user.User;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Service;

/** Routes only successfully saved translations to a dedicated review request. */
@Service
public class SourceChangeReviewService {
  private final SourceChangeReviewTransactionService transactions;

  public SourceChangeReviewService(SourceChangeReviewTransactionService transactions) {
    this.transactions = transactions;
  }

  public ReviewResult create(
      String importId,
      ReviewProjectOptions options,
      List<SourceResult> sources,
      User operator,
      boolean dryRun) {
    if (options == null) return new ReviewResult("NONE", List.of(), null);
    if (options.name() == null
        || options.name().isBlank()
        || options.name().length() > 255
        || (options.teamId() != null && options.teamId() < 1)
        || (options.locales() != null
            && options.locales().stream().anyMatch(locale -> locale == null || locale.isBlank()))) {
      return new ReviewResult(
          "FAILED", List.of(), "Review name is required; team and locales must be valid.");
    }
    if (sources.stream()
        .anyMatch(
            source ->
                source.status() == ItemStatus.CONFLICT || source.status() == ItemStatus.INVALID)) {
      return new ReviewResult(
          "FAILED",
          List.of(),
          "Review creation waits until every source succeeds. Retry the same bundle after resolving source conflicts.");
    }
    Map<String, List<TranslationResult>> byLocale = new TreeMap<>();
    for (SourceResult source : sources) {
      if (source.status() != ItemStatus.APPLIED
          && source.status() != ItemStatus.REPLAYED
          && !(dryRun && source.status() == ItemStatus.PREVIEWED)) continue;
      for (TranslationResult target : source.translations()) {
        if (target.action() == Decision.SKIP || target.target() == null) continue;
        if (options.locales() != null
            && !options.locales().isEmpty()
            && !options.locales().contains(target.locale())) continue;
        byLocale.computeIfAbsent(target.locale(), ignored -> new ArrayList<>()).add(target);
      }
    }
    if (byLocale.isEmpty()) return new ReviewResult("SKIPPED", List.of(), null);
    if (dryRun) return new ReviewResult("PREVIEWED", List.of(), null);
    List<Long> projects = new ArrayList<>();
    List<String> failures = new ArrayList<>();
    for (var locale : byLocale.entrySet()) {
      try {
        var targets =
            locale.getValue().stream()
                .sorted(Comparator.comparing(TranslationResult::tmTextUnitId))
                .distinct()
                .toList();
        try {
          projects.addAll(
              transactions.create(importId, locale.getKey(), options, targets, operator));
        } catch (RuntimeException failure) {
          // The REQUIRES_NEW create transaction has already rolled back. A concurrent winner may
          // now have the same immutable receipt; never recover inside the failed transaction.
          var replayed =
              transactions.replayAfterFailure(
                  importId, locale.getKey(), options, targets, operator);
          if (replayed == null) throw failure;
          projects.addAll(replayed);
        }
      } catch (RuntimeException failure) {
        // Saved source items remain committed. Retrying the same payload resumes review creation.
        failures.add(locale.getKey() + ": " + safeMessage(failure));
      }
    }
    return new ReviewResult(
        failures.isEmpty() ? "CREATED" : "FAILED",
        List.copyOf(projects),
        failures.isEmpty() ? null : String.join("; ", failures));
  }

  private String safeMessage(RuntimeException failure) {
    return failure instanceof IllegalArgumentException || failure instanceof IllegalStateException
        ? failure.getMessage()
        : "Review creation failed; retry the same bundle.";
  }
}
