package com.box.l10n.mojito.service.integrityconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.AssetIntegrityChecker;
import com.box.l10n.mojito.entity.IntegrityCheckerConfiguration.Rule;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.rest.client.RepositoryClient;
import com.box.l10n.mojito.rest.integrityconfig.IntegrityCheckerConfigurationWS.Catalog;
import com.box.l10n.mojito.rest.integrityconfig.IntegrityCheckerConfigurationWS.Selection;
import com.box.l10n.mojito.rest.integrityconfig.IntegrityCheckerConfigurationWS.Settings;
import com.box.l10n.mojito.rest.integrityconfig.IntegrityCheckerConfigurationWS.UpdateRequest;
import com.box.l10n.mojito.service.assetExtraction.ServiceTestBase;
import com.box.l10n.mojito.service.assetintegritychecker.AssetIntegrityCheckerRepository;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckerFactory;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckerType;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService.Configuration;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.box.l10n.mojito.test.TestIdWatcher;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.client.HttpClientErrorException;

public class IntegrityCheckerConfigurationTest extends ServiceTestBase {
  private static final String CONFIGURATIONS = "/api/integrity-checker-configurations";

  @org.junit.Rule public TestIdWatcher testIdWatcher = new TestIdWatcher();

  @Autowired IntegrityCheckerConfigurationService integrityCheckerConfigurationService;
  @Autowired RepositoryService repositoryService;
  @Autowired AssetIntegrityCheckerRepository assetIntegrityCheckerRepository;
  @Autowired IntegrityCheckerFactory integrityCheckerFactory;
  @Autowired RepositoryClient repositoryClient;

  @Test
  public void editedConfigurationsApplyToEveryLinkedRepositoryAndUnlinkingRestoresLocalChecks()
      throws Exception {
    Repository first = repositoryWithLocalChecker("first");
    Repository second = repositoryWithLocalChecker("second");
    Repository third = repositoryWithLocalChecker("third");
    String name = "Shared checks " + first.getId();
    Rule initial = new Rule("json", IntegrityCheckerType.FORMATJS);
    var configuration =
        authenticatedRestTemplate.postForObject(
            CONFIGURATIONS,
            new UpdateRequest(name, List.of(initial, initial)),
            Configuration.class);
    assertThat(configuration.rules()).containsExactly(initial);
    for (Repository repository : List.of(first, second)) {
      var settings =
          authenticatedRestTemplate.putForObject(
              "/api/repositories/" + repository.getId() + "/integrity-checkers",
              new Selection(configuration.id()),
              Settings.class);
      assertThat(settings.effectiveRules()).containsExactly(initial);
      assertThat(settings.localRules())
          .containsExactly(new Rule("json", IntegrityCheckerType.MESSAGE_FORMAT));
      assertChecks(repository, "messages.en.json", IntegrityCheckerType.FORMATJS);
      assertChecks(repository, "messages.JSON");
    }
    var rules =
        List.of(
            new Rule("json", IntegrityCheckerType.EMAIL), new Rule("", IntegrityCheckerType.URL));
    var updated =
        authenticatedRestTemplate.putForObject(
            CONFIGURATIONS + "/" + configuration.id(),
            new UpdateRequest(name, rules),
            Configuration.class);
    assertThat(updated.repositoryIds()).containsExactly(first.getId(), second.getId());
    assertThat(
            authenticatedRestTemplate.getForObject(CONFIGURATIONS, Catalog.class).configurations())
        .contains(updated);
    for (Repository repository : List.of(first, second)) {
      assertChecks(repository, "messages.json", IntegrityCheckerType.EMAIL);
      assertChecks(repository, "messages", IntegrityCheckerType.URL);
    }
    assertChecks(third, "messages.json", IntegrityCheckerType.MESSAGE_FORMAT);
    repositoryClient.updateRepository(
        first.getName(), null, "Updated description", null, Set.of(), null);
    var details = repositoryClient.getRepositoryByName(first.getName());
    assertThat(details.getIntegrityCheckerConfigurationName()).isEqualTo(name);
    assertThat(details.getEffectiveIntegrityCheckers()).hasSize(2);
    assertThat(details.getIntegrityCheckers())
        .singleElement()
        .satisfies(
            checker ->
                assertThat(checker.getIntegrityCheckerType().name()).isEqualTo("MESSAGE_FORMAT"));

    integrityCheckerConfigurationService.save(configuration.id(), name, List.of());
    assertChecks(first, "messages.json");
    assertThat(repositoryClient.getRepositoryById(first.getId()).getEffectiveIntegrityCheckers())
        .isEmpty();
    assertThat(repositoryClient.getRepositories(null))
        .filteredOn(repository -> repository.getId().equals(first.getId()))
        .singleElement()
        .satisfies(repository -> assertThat(repository.getIntegrityCheckers()).isEmpty());
    var unlinked =
        authenticatedRestTemplate.putForObject(
            "/api/repositories/" + first.getId() + "/integrity-checkers",
            JsonNodeFactory.instance.objectNode().putNull("configurationId"),
            Settings.class);
    assertThat(unlinked.configurationId()).isNull();
    assertThat(unlinked.effectiveRules()).isEqualTo(unlinked.localRules());
    assertThat(unlinked.localRules())
        .containsExactly(new Rule("json", IntegrityCheckerType.MESSAGE_FORMAT));
    assertChecks(first, "messages.json", IntegrityCheckerType.MESSAGE_FORMAT);
    assertChecks(second, "messages.json");
  }

  @Test
  public void repositoryPatchOnlyChangesCheckerRulesWhenTheyAreSupplied() throws Exception {
    Repository repository = repositoryWithLocalChecker("patch");
    Long id = repository.getId();
    String path = "/api/repositories/" + id;
    var shared = integrityCheckerConfigurationService.save(null, "Patch rules " + id, List.of());
    integrityCheckerConfigurationService.updateSelection(id, shared.id());

    authenticatedRestTemplate.patch(path, Map.of("description", "New description"));
    var updated = repositoryClient.getRepositoryById(id);
    assertThat(updated.getDescription()).isEqualTo("New description");
    assertThat(updated.getIntegrityCheckers()).hasSize(1);

    var clearRules = Map.of("assetIntegrityCheckers", List.of());
    assertThatThrownBy(() -> authenticatedRestTemplate.patch(path, clearRules))
        .isInstanceOf(HttpClientErrorException.BadRequest.class);
    integrityCheckerConfigurationService.updateSelection(id, null);
    authenticatedRestTemplate.patch(path, clearRules);
    assertThat(repositoryClient.getRepositoryById(id).getIntegrityCheckers()).isEmpty();
  }

  @Test
  public void rejectsDuplicateNamesAndInvalidExtensions() {
    String name = "Shared checks " + UUID.randomUUID();
    integrityCheckerConfigurationService.save(null, name, List.of());
    assertThatThrownBy(
            () ->
                integrityCheckerConfigurationService.save(
                    null, name.toUpperCase(java.util.Locale.ROOT), List.of()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("already in use");
    for (String extension : List.of("*.json", "en/json", "en\\json", "a b", ".xml")) {
      assertThatThrownBy(
              () ->
                  integrityCheckerConfigurationService.save(
                      null, name + "2", List.of(new Rule(extension, IntegrityCheckerType.URL))))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("extension");
    }
  }

  private Repository repositoryWithLocalChecker(String suffix) throws Exception {
    var repository = repositoryService.createRepository(testIdWatcher.getEntityName(suffix));
    var checker = new AssetIntegrityChecker();
    checker.setRepository(repository);
    checker.setAssetExtension("json");
    checker.setIntegrityCheckerType(IntegrityCheckerType.MESSAGE_FORMAT);
    assetIntegrityCheckerRepository.save(checker);
    return repository;
  }

  private void assertChecks(Repository repository, String path, IntegrityCheckerType... expected) {
    var asset = new Asset();
    asset.setRepository(repository);
    asset.setPath(path);
    assertThat(integrityCheckerFactory.getTextUnitCheckers(asset))
        .extracting(checker -> checker.getClass().getName())
        .containsExactlyInAnyOrderElementsOf(
            java.util.Arrays.stream(expected).map(IntegrityCheckerType::getClassName).toList());
  }
}
