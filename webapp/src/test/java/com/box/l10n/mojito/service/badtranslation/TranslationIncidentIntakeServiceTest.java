package com.box.l10n.mojito.service.badtranslation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.TranslationIncident;
import com.box.l10n.mojito.entity.TranslationIncidentStatus;
import com.box.l10n.mojito.service.agentreview.AgentReviewStateService;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitRevisionService;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

public class TranslationIncidentIntakeServiceTest {
  private final TranslationIncidentRepository incidents = mock(TranslationIncidentRepository.class);
  private final AgentReviewStateService reviewedStates = mock(AgentReviewStateService.class);
  private final TMTextUnitCurrentVariantRepository currents =
      mock(TMTextUnitCurrentVariantRepository.class);
  private final EntityManager entities = mock(EntityManager.class);
  private final TMTextUnitRevisionService revisions = mock(TMTextUnitRevisionService.class);
  private final TranslationIncidentIntakeService service =
      new TranslationIncidentIntakeService(
          incidents, reviewedStates, currents, entities, revisions);
  private final TMTextUnit source = new TMTextUnit();
  private final TMTextUnitCurrentVariant current = new TMTextUnitCurrentVariant();
  private final TMTextUnitVariant variant = new TMTextUnitVariant();
  private final TranslationIncident incident = new TranslationIncident();
  private ThreadBoundTransactionAdvice transactions;

  @Before
  public void setup() {
    var manager = mock(PlatformTransactionManager.class);
    when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    transactions = new ThreadBoundTransactionAdvice(manager);
    source.setId(1L);
    source.setContent("A quiet page");
    current.setId(2L);
    current.setTmTextUnitVariant(variant);
    variant.setId(3L);
    variant.setContent("Une page tranquille");
    variant.setStatus(TMTextUnitVariant.Status.REVIEW_NEEDED);
    variant.setIncludedInLocalizedFile(true);
    incident.setSelectedTmTextUnitId(1L);
    incident.setResolvedLocaleId(4L);
    incident.setSelectedSource(source.getContent());
    incident.setSelectedTmTextUnitVariantId(3L);
    incident.setSelectedTarget(variant.getContent());
    incident.setSelectedTranslationStatus("REVIEW_NEEDED");
    incident.setSelectedIncludedInLocalizedFile(true);
    when(revisions.watch(1L, 4L)).thenReturn(true);
    when(entities.find(TMTextUnit.class, 1L)).thenReturn(source);
    when(currents.findByLocale_IdAndTmTextUnit_Id(4L, 1L)).thenReturn(current);
  }

  @After
  public void close() {
    transactions.close();
  }

  @Test
  public void refreshesVariantAfterWatchingBeforeValidatingIncidentSnapshot() {
    doAnswer(
            invocation -> {
              variant.setStatus(TMTextUnitVariant.Status.APPROVED);
              return null;
            })
        .when(entities)
        .refresh(variant);

    assertThatThrownBy(() -> service.create(incident, "wording"))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("Translation changed during lookup");

    var order = inOrder(revisions, entities, currents);
    order.verify(revisions).watch(1L, 4L);
    order.verify(entities).find(TMTextUnit.class, 1L);
    order.verify(entities).refresh(source);
    order.verify(currents).findByLocale_IdAndTmTextUnit_Id(4L, 1L);
    order.verify(entities).refresh(current);
    order.verify(entities).refresh(variant);
    verifyNoInteractions(incidents, reviewedStates);
  }

  @Test
  public void repeatedGuardDoesNotDiscardManagedStatusChange() {
    when(revisions.watch(1L, 4L)).thenReturn(false);
    variant.setStatus(TMTextUnitVariant.Status.APPROVED);

    assertThatThrownBy(() -> service.create(incident, "wording"))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("Translation changed during lookup");

    verify(entities, never()).refresh(any());
    verifyNoInteractions(incidents, reviewedStates);
  }

  @Test
  public void watchesMissingTranslationBeforeRejectingStaleIncidentSnapshot() {
    when(currents.findByLocale_IdAndTmTextUnit_Id(4L, 1L)).thenReturn(null);

    assertThatThrownBy(() -> service.create(incident, "wording"))
        .isInstanceOf(ResponseStatusException.class)
        .hasMessageContaining("Translation changed during lookup");

    verify(revisions).watch(1L, 4L);
    verifyNoInteractions(incidents, reviewedStates);
  }

  @Test
  public void activeFingerprintCollisionIsAConflictWithoutReusingTheFailedTransaction() {
    incident.setSelectedTmTextUnitId(null);
    incident.setStatus(TranslationIncidentStatus.OPEN);
    var failure =
        new DataIntegrityViolationException(
            "Duplicate intake",
            new ConstraintViolationException(
                "Duplicate intake",
                new SQLException("duplicate key", "23505"),
                "PUBLIC.\"uk__translation_incident__active_intake\""));
    when(incidents.saveAndFlush(incident)).thenThrow(failure);

    assertThatThrownBy(() -> service.create(incident, "wording"))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            conflict -> {
              assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
              assertThat(conflict.getCause()).isSameAs(failure);
            });

    verify(incidents, times(1)).findByActiveIntakeFingerprint(any());
    verify(incidents, times(1)).saveAndFlush(incident);
    verifyNoInteractions(entities, revisions, currents, reviewedStates);
  }

  @Test
  public void unrelatedUniqueConstraintFailureIsNotMisreportedAsDuplicateIntake() {
    var failure =
        new DataIntegrityViolationException(
            "Another unique key",
            new ConstraintViolationException(
                "Another unique key", new SQLException("duplicate key", "23505"), "OTHER_KEY"));
    when(incidents.saveAndFlush(incident)).thenThrow(failure);

    assertThatThrownBy(() -> service.saveOrReuse(incident)).isSameAs(failure);
  }

  @Test
  public void missingRequiredDataIsNotMisreportedAsDuplicateIntake() {
    var failure = new DataIntegrityViolationException("A required field is missing");
    when(incidents.saveAndFlush(incident)).thenThrow(failure);

    assertThatThrownBy(() -> service.saveOrReuse(incident)).isSameAs(failure);
  }
}
