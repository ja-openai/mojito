package com.box.l10n.mojito.service.translation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.Before;
import org.junit.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

public class TextUnitUpsertServiceTest {
  private final TextUnitUpsertTransactionService transactions =
      mock(TextUnitUpsertTransactionService.class);
  private final UserService users = mock(UserService.class);
  private final TextUnitUpsertService service = new TextUnitUpsertService(transactions, users);
  private final User operator = new User();

  @Before
  public void setup() {
    operator.setId(7L);
    operator.setEnabled(true);
    when(users.isCurrentUserAdmin()).thenReturn(true);
    when(users.getCurrentUser()).thenReturn(Optional.of(operator));
  }

  @Test
  public void enabledAdminCanPreviewOrApplyTheValidatedBatch() {
    var rows = List.of(row());
    for (boolean dryRun : List.of(true, false)) {
      var expected = new TextUnitUpsertService.Result(dryRun, List.of());
      when(transactions.upsert(rows, operator, dryRun)).thenReturn(expected);
      assertThat(service.upsert(rows, dryRun)).isSameAs(expected);
      verify(transactions).upsert(rows, operator, dryRun);
    }
  }

  @Test
  public void authorizationPrecedesRequestValidationAndRequiresAnEnabledAdmin() {
    when(users.isCurrentUserAdmin()).thenReturn(false);
    assertThatThrownBy(() -> service.upsert(null, false)).isInstanceOf(AccessDeniedException.class);
    when(users.isCurrentUserAdmin()).thenReturn(true);
    operator.setEnabled(false);
    assertThatThrownBy(() -> service.upsert(List.of(row()), false))
        .isInstanceOf(AccessDeniedException.class);
    when(users.getCurrentUser()).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.upsert(List.of(row()), true))
        .isInstanceOf(AccessDeniedException.class);
    verifyNoInteractions(transactions);
  }

  @Test
  public void rejectsEmptyOversizedAndMalformedBatchesBeforeTheTransaction() {
    invalid(null);
    invalid(List.of());
    invalid(Collections.nCopies(TextUnitUpsertService.MAX_TEXT_UNITS + 1, row()));
    invalid(Arrays.asList(row(), null));
    List<Consumer<TextUnitDTO>> changes =
        List.of(
            r -> r.setAssetId(null),
            r -> r.setAssetId(0L),
            r -> r.setName(null),
            r -> r.setName("  "),
            r -> r.setSource(null),
            r -> r.setLocaleId(-1L),
            r -> r.setTmTextUnitId(0L),
            r -> r.setTmTextUnitVariantId(-1L),
            r -> r.setTmTextUnitCurrentVariantId(0L));
    for (var change : changes) {
      var row = row();
      change.accept(row);
      invalid(List.of(row));
    }
    verifyNoInteractions(transactions);
  }

  @Test
  public void requiresClearingAllThreeTmIdsWhenResolvingAChangedSource() {
    for (boolean currentId : List.of(true, false)) {
      var row = row();
      if (currentId) row.setTmTextUnitCurrentVariantId(200L);
      else row.setTmTextUnitVariantId(300L);
      invalid(List.of(row));
    }
    var sourceOnly = row();
    sourceOnly.setTmTextUnitId(100L);
    sourceOnly.setTmTextUnitVariantId(300L);
    sourceOnly.setTarget(null);
    invalid(List.of(sourceOnly));
    var missingLocale = row();
    missingLocale.setLocaleId(null);
    invalid(List.of(missingLocale));
    verifyNoInteractions(transactions);
  }

  @Test
  public void allowsSourceOnlyRowsAndExplicitEmptyTargets() {
    var sourceOnly = row();
    sourceOnly.setTarget(null);
    sourceOnly.setLocaleId(null);
    var emptyTarget = row();
    emptyTarget.setTarget("");
    var rows = List.of(sourceOnly, emptyTarget);
    service.upsert(rows, true);
    verify(transactions).upsert(rows, operator, true);
  }

  @Test
  public void boundsEveryTextFieldAndAggregateBatchSize() {
    List<Consumer<TextUnitDTO>> oversizedFields =
        List.of(
            r -> r.setName(oversized()), r -> r.setSource(oversized()),
            r -> r.setComment(oversized()), r -> r.setTarget(oversized()),
            r -> r.setTargetComment(oversized()), r -> r.setTargetLocale(oversized()),
            r -> r.setRepositoryName(oversized()), r -> r.setAssetPath(oversized()),
            r -> r.setPluralForm(oversized()), r -> r.setPluralFormOther(oversized()));
    for (var change : oversizedFields) {
      var row = row();
      change.accept(row);
      invalid(List.of(row));
    }
    var rows = new ArrayList<TextUnitDTO>();
    for (int i = 0; i < 41; i++) {
      var row = row();
      row.setSource("x".repeat(TextUnitUpsertService.MAX_TEXT_CHARACTERS));
      rows.add(row);
    }
    invalid(rows);
    verifyNoInteractions(transactions);
  }

  @Test
  public void convertsDatabaseRacesToAConflictWithoutLeakingDatabaseDetails() {
    when(transactions.upsert(any(), any(), anyBoolean()))
        .thenThrow(new DataIntegrityViolationException("private database diagnostic"));
    assertThatThrownBy(() -> service.upsert(List.of(row()), false))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            error -> {
              assertThat(error.getStatusCode().value()).isEqualTo(409);
              assertThat(error.getReason())
                  .contains("changed concurrently")
                  .doesNotContain("private database diagnostic");
            });
  }

  private void invalid(List<TextUnitDTO> rows) {
    assertThatThrownBy(() -> service.upsert(rows, false))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            error -> assertThat(error.getStatusCode().value()).isEqualTo(400));
  }

  private static String oversized() {
    return "x".repeat(TextUnitUpsertService.MAX_TEXT_CHARACTERS + 1);
  }

  private static TextUnitDTO row() {
    var row = new TextUnitDTO();
    row.setAssetId(2L);
    row.setName("garden.heading");
    row.setSource("Welcome to the garden");
    row.setTarget("Bienvenue au jardin");
    row.setLocaleId(20L);
    return row;
  }
}
