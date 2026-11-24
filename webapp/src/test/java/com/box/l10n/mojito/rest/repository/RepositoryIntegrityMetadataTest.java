package com.box.l10n.mojito.rest.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.AssetIntegrityChecker;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.rest.View;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckerType;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService.Rule;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService.Settings;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.Before;
import org.junit.Test;
import org.springframework.http.HttpStatus;

public class RepositoryIntegrityMetadataTest {
  private RepositoryWS endpoint;
  private Repository repository;
  private Set<AssetIntegrityChecker> localRules;

  @Before
  public void setUp() throws Exception {
    endpoint = new RepositoryWS();
    endpoint.repositoryRepository = mock(RepositoryRepository.class);
    endpoint.repositoryService = mock(RepositoryService.class);
    endpoint.integrityCheckerConfigurationService =
        mock(IntegrityCheckerConfigurationService.class);
    repository = new Repository();
    repository.setId(7L);
    repository.setName("sample-repository");
    var local = new AssetIntegrityChecker();
    local.setAssetExtension("properties");
    local.setIntegrityCheckerType(IntegrityCheckerType.MESSAGE_FORMAT);
    localRules = Set.of(local);
    repository.setAssetIntegrityCheckers(localRules);
    when(endpoint.repositoryRepository.findById(7L)).thenReturn(Optional.of(repository));
    when(endpoint.repositoryService.findRepositoriesIsNotDeletedOrderByName("sample-repository"))
        .thenReturn(List.of(repository));
    when(endpoint.integrityCheckerConfigurationService.getSettings(7L))
        .thenReturn(
            new Settings(
                3L,
                "formatjs-monorepo",
                List.of(new Rule("properties", IntegrityCheckerType.MESSAGE_FORMAT)),
                List.of(new Rule("json", IntegrityCheckerType.FORMATJS))));
  }

  @Test
  public void getByIdIncludesEffectiveMetadataWithoutChangingPersistedLocalCollection()
      throws Exception {
    Repository result = endpoint.getRepositoryById(7L);
    assertThat(result.getAssetIntegrityCheckers()).isSameAs(localRules);
    assertThat(result.getIntegrityCheckerConfigurationName()).isEqualTo("formatjs-monorepo");
    assertThat(result.getEffectiveIntegrityCheckers())
        .extracting(AssetIntegrityChecker::getIntegrityCheckerType)
        .containsExactly(IntegrityCheckerType.FORMATJS);
    ObjectMapper json = JsonMapper.builder().disable(MapperFeature.DEFAULT_VIEW_INCLUSION).build();
    var response =
        json.readTree(json.writerWithView(View.Repository.class).writeValueAsString(result));
    assertThat(response.path("assetIntegrityCheckers").get(0).path("integrityCheckerType").asText())
        .isEqualTo("MESSAGE_FORMAT");
    assertThat(
            response
                .path("effectiveIntegrityCheckers")
                .get(0)
                .path("integrityCheckerType")
                .asText())
        .isEqualTo("FORMATJS");
    assertThat(response.path("integrityCheckerConfigurationName").asText())
        .isEqualTo("formatjs-monorepo");
  }

  @Test
  public void nameLookupIncludesEffectiveMetadataForCli() throws Exception {
    Repository result = endpoint.getRepositories("sample-repository").get(0);
    assertThat(result.getAssetIntegrityCheckers()).isSameAs(localRules);
    assertThat(result.getIntegrityCheckerConfigurationName()).isEqualTo("formatjs-monorepo");
    assertThat(result.getEffectiveIntegrityCheckers()).hasSize(1);
  }

  @Test
  public void responseMetadataCannotBeWrittenBackIntoTheEntity() throws Exception {
    Repository request =
        new ObjectMapper()
            .readValue(
                """
        {"effectiveIntegrityCheckers":[{"assetExtension":"json","integrityCheckerType":"FORMATJS"}],
         "integrityCheckerConfigurationName":"other-config"}
        """,
                Repository.class);
    assertThat(request.getEffectiveIntegrityCheckers()).isNull();
    assertThat(request.getIntegrityCheckerConfigurationName()).isNull();
    assertThat(request.getAssetIntegrityCheckers()).isEmpty();
  }

  @Test
  public void returnsBadRequestWhenLegacyCheckerWriteConflictsWithNamedConfiguration()
      throws Exception {
    doThrow(new IllegalArgumentException("Switch to repository rules before editing them."))
        .when(endpoint.repositoryService)
        .updateRepository(any(), any(), any(), any(), any(), any());
    var response = endpoint.updateRepository(7L, new Repository());
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(response.getBody()).isEqualTo("Switch to repository rules before editing them.");
  }
}
