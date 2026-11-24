package com.box.l10n.mojito.service.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.box.l10n.mojito.service.assetExtraction.ServiceTestBase;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.Scope;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@TestPropertySource(
    properties = "spring.datasource.url=jdbc:hsqldb:mem:global-settings-persistence;hsqldb.tx=mvcc")
public class GlobalSettingsPersistenceTest extends ServiceTestBase {

  @Autowired ConfigurationHistoryService configurationHistoryService;
  @Autowired GlobalGenerationService globalGenerationService;
  @Autowired RepositoryTargetLocalesService repositoryTargetLocalesService;
  @Autowired PlatformTransactionManager transactionManager;

  @Test
  public void savingGenerationExclusionsPreservesTargetsChangedSinceTheSettingsWereRead()
      throws RepositoryLocaleCreationException {
    var transaction = new TransactionTemplate(transactionManager);
    var otherTransaction = new TransactionTemplate(transactionManager);
    otherTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

    transaction.executeWithoutResult(
        ignored -> {
          assertThat(globalGenerationService.getExcludedLocaleTags()).isEmpty();
          otherTransaction.executeWithoutResult(
              other -> {
                try {
                  repositoryTargetLocalesService.updateGlobalLocaleTags(List.of("fr-FR", "ja-JP"));
                } catch (RepositoryLocaleCreationException e) {
                  throw new AssertionError(e);
                }
              });
          globalGenerationService.updateExcludedLocaleTags(List.of("de-DE"));
        });

    assertThat(repositoryTargetLocalesService.getGlobalLocaleTags())
        .containsExactly("fr-FR", "ja-JP");
    assertThat(globalGenerationService.getExcludedLocaleTags()).containsExactly("de-DE");
    repositoryTargetLocalesService.updateGlobalLocaleTags(List.of("de-DE"));
    var targetChanges =
        configurationHistoryService.page(Scope.TRANSLATION_LOCALES, null, null).items();
    assertThat(targetChanges)
        .extracting(item -> item.before())
        .containsExactly(
            Map.of("targetLocaleTags", List.of("fr-FR", "ja-JP")),
            Map.of("targetLocaleTags", List.of()));
    assertThat(targetChanges)
        .extracting(item -> item.after())
        .containsExactly(
            Map.of("targetLocaleTags", List.of("de-DE")),
            Map.of("targetLocaleTags", List.of("fr-FR", "ja-JP")));
  }
}
