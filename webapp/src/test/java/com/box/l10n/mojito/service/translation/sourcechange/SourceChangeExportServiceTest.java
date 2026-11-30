package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import java.util.HashSet;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

public class SourceChangeExportServiceTest {
  private ThreadBoundTransactionAdvice advice;

  @Before
  public void transactions() {
    var manager = mock(PlatformTransactionManager.class);
    when(manager.getTransaction(org.mockito.ArgumentMatchers.any()))
        .thenReturn(new SimpleTransactionStatus());
    advice = new ThreadBoundTransactionAdvice(manager);
  }

  @After
  public void close() {
    advice.close();
  }

  @Test
  public void prepopulatesAllConfiguredTargetsAndKeepsMissingDifferentFromDeleted() {
    var f = new SourceChangeTransactionServiceTest.Fixture();
    f.repository.setRepositoryLocales(new HashSet<>(f.configured.values()));
    when(f.currents.findByTmTextUnit_Id(100L)).thenReturn(List.of(f.current(100L, 20L)));
    var service = new SourceChangeExportService(f.units, f.currents);
    var result = service.export(new ExportRequest(List.of(100L), null));
    var source = result.strings().getFirst();
    assertThat(result.dryRun()).isTrue();
    assertThat(source.newSource()).isEqualTo(source.source());
    assertThat(source.translations()).extracting(Translation::locale).containsExactly("de", "fr");
    assertThat(source.translations().getFirst().decision()).isEqualTo(Decision.SKIP);
    assertThat(source.translations().getFirst().tmTextUnitCurrentVariantId()).isNull();
    assertThat(source.translations().get(1).decision()).isEqualTo(Decision.REUSE);
    var deleted = f.target(f.donor, 21L, "deleted");
    deleted.setTmTextUnitVariant(null);
    f.current(100L, 20L).setUpdatePolicy(TranslationUpdatePolicy.PRESERVE);
    when(f.currents.findByTmTextUnit_Id(100L)).thenReturn(List.of(deleted, f.current(100L, 20L)));
    var changed = service.export(new ExportRequest(List.of(100L), null)).strings().getFirst();
    assertThat(changed.translations()).allMatch(row -> row.decision() == Decision.SKIP);
    assertThat(changed.translations().getFirst().tmTextUnitCurrentVariantId())
        .isEqualTo(deleted.getId());
    assertThat(changed.translations().get(1).newTarget()).isEqualTo("C'est prêt");
  }

  @Test
  public void virtualSourcesExportTheSameBaselinesAndTargetsWithoutChangingTheAsset() {
    var f = new SourceChangeTransactionServiceTest.Fixture();
    f.asset.setVirtual(true);
    f.repository.setRepositoryLocales(new HashSet<>(f.configured.values()));
    when(f.currents.findByTmTextUnit_Id(100L)).thenReturn(List.of(f.current(100L, 20L)));
    var service = new SourceChangeExportService(f.units, f.currents);

    var result = service.export(new ExportRequest(List.of(100L), null));

    var source = result.strings().getFirst();
    assertThat(source.tmTextUnitId()).isEqualTo(100L);
    assertThat(source.assetId()).isEqualTo(f.asset.getId());
    assertThat(source.source()).isEqualTo("It's ready");
    assertThat(source.newSource()).isEqualTo(source.source());
    assertThat(source.translations()).extracting(Translation::locale).containsExactly("de", "fr");
    assertThat(source.translations().getFirst().decision()).isEqualTo(Decision.SKIP);
    assertThat(source.translations().get(1)).isEqualTo(f.bundle().translations().getFirst());
    assertThat(f.asset.getVirtual()).isTrue();
    verifyNoInteractions(f.tm, f.entities, f.receipts);

    f.asset.setDeleted(true);
    SourceChangeTransactionServiceTest.fails(
        409, () -> service.export(new ExportRequest(List.of(100L), null)));
  }

  @Test
  public void explicitLocalesMustBeConfiguredAndNeverSourceLocale() {
    var f = new SourceChangeTransactionServiceTest.Fixture();
    f.repository.setRepositoryLocales(new HashSet<>(f.configured.values()));
    when(f.currents.findByTmTextUnit_Id(100L)).thenReturn(List.of(f.current(100L, 20L)));
    var service = new SourceChangeExportService(f.units, f.currents);
    assertThat(
            service
                .export(new ExportRequest(List.of(100L), List.of("fr")))
                .strings()
                .getFirst()
                .translations())
        .extracting(Translation::locale)
        .containsExactly("fr");
    for (String tag : List.of("en", "unknown")) {
      assertThatThrownBy(() -> service.export(new ExportRequest(List.of(100L), List.of(tag))))
          .isInstanceOf(ResponseStatusException.class);
    }
  }
}
