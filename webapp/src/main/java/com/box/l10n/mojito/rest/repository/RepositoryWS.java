package com.box.l10n.mojito.rest.repository;

import static com.box.l10n.mojito.rest.repository.BranchSpecification.branchStatisticTranslated;
import static com.box.l10n.mojito.rest.repository.BranchSpecification.createdBefore;
import static com.box.l10n.mojito.rest.repository.BranchSpecification.deletedEquals;
import static com.box.l10n.mojito.rest.repository.BranchSpecification.nameEquals;
import static com.box.l10n.mojito.rest.repository.BranchSpecification.repositoryEquals;
import static com.box.l10n.mojito.specification.Specifications.ifParamNotNull;
import static com.box.l10n.mojito.specification.Specifications.where;
import static org.slf4j.LoggerFactory.getLogger;

import com.box.l10n.mojito.entity.AssetIntegrityChecker;
import com.box.l10n.mojito.entity.Branch;
import com.box.l10n.mojito.entity.IntegrityCheckerConfiguration;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.PollableTask;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Mode;
import com.box.l10n.mojito.entity.RepositoryIntegrityConfiguration;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.rest.View;
import com.box.l10n.mojito.rest.repository.RepositorySummaryResponse.AssetIntegrityCheckerSummary;
import com.box.l10n.mojito.security.RepositoryTokenAccess;
import com.box.l10n.mojito.service.NormalizationUtils;
import com.box.l10n.mojito.service.branch.BranchRepository;
import com.box.l10n.mojito.service.branch.BranchService;
import com.box.l10n.mojito.service.integrityconfig.RepositoryIntegrityConfigurationRepository;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService.RecommendationPreference;
import com.box.l10n.mojito.service.pollableTask.PollableFuture;
import com.box.l10n.mojito.service.repository.RepositoryLocaleCreationException;
import com.box.l10n.mojito.service.repository.RepositoryNameAlreadyUsedException;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.box.l10n.mojito.service.repository.RepositorySummaryService;
import com.box.l10n.mojito.service.tm.TMImportService;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.annotation.JsonView;
import jakarta.servlet.http.HttpServletRequest;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * @author wyau
 */
@RestController
public class RepositoryWS {

  /** logger */
  static Logger logger = getLogger(RepositoryWS.class);

  @Autowired RepositoryTokenAccess repositoryTokenAccess;

  @Autowired TMImportService tmImportService;

  @Autowired RepositoryRepository repositoryRepository;

  @Autowired RepositoryService repositoryService;

  @Autowired RepositoryIntegrityConfigurationRepository repositoryIntegrityConfigurationRepository;

  @Autowired RepositorySummaryService repositorySummaryService;

  @Autowired BranchRepository branchRepository;

  @Autowired BranchService branchService;

  @JsonView(View.Repository.class)
  @RequestMapping(value = "/api/repositories/{repositoryId}", method = RequestMethod.GET)
  public RepositoryDetails getRepositoryById(@PathVariable Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    Repository repository = repositoryRepository.findById(repositoryId).orElse(null);

    if (repository == null) {
      throw new RepositoryWithIdNotFoundException(repositoryId);
    }

    return RepositoryDetails.of(
        repository,
        repositoryIntegrityConfigurationRepository
            .findSelectedConfiguration(repositoryId)
            .orElse(null));
  }

  @JsonView(View.Repository.class)
  public record RepositoryDetails(
      @JsonUnwrapped Repository repository,
      @JsonInclude(JsonInclude.Include.NON_NULL) String integrityCheckerConfigurationName,
      @JsonInclude(JsonInclude.Include.NON_NULL)
          List<AssetIntegrityCheckerSummary> effectiveIntegrityCheckers) {
    static RepositoryDetails of(
        Repository repository, IntegrityCheckerConfiguration configuration) {
      if (configuration == null) return new RepositoryDetails(repository, null, null);
      return new RepositoryDetails(
          repository,
          configuration.getName(),
          configuration.getRules().stream().map(AssetIntegrityCheckerSummary::fromRule).toList());
    }
  }

  /**
   * Gets all undeleted repositories with @{link View.RepositorySummary}
   *
   * @return List of {@link Repository}s
   */
  @JsonView(View.RepositorySummary.class)
  @RequestMapping(value = "/api/legacy/repositories", method = RequestMethod.GET)
  @ResponseStatus(HttpStatus.OK)
  public List<Repository> getRepositoriesLegacy() {
    return repositoryService.findRepositoriesIsNotDeletedOrderByName(null);
  }

  @RequestMapping(value = "/api/repositories", method = RequestMethod.GET)
  @ResponseStatus(HttpStatus.OK)
  public List<RepositorySummaryResponse> getRepositories() {
    return repositorySummaryService.getRepositorySummaries();
  }

  /**
   * Gets repository matching the given name
   *
   * @param repositoryName To filer on the name. Can be {@code null}
   * @return List of {@link Repository}s
   */
  @JsonView(View.Repository.class)
  @RequestMapping(value = "/api/repositories", params = "name", method = RequestMethod.GET)
  @ResponseStatus(HttpStatus.OK)
  public List<RepositoryDetails> getRepositories(
      @RequestParam(value = "name", required = true) String repositoryName) {
    var repositories = repositoryService.findRepositoriesIsNotDeletedOrderByName(repositoryName);
    if (repositoryTokenAccess.isScoped()) {
      if (repositories.size() != 1) {
        throw new AccessDeniedException("Repository service token access denied");
      }
      repositoryTokenAccess.requireRepository(repositories.getFirst());
    }
    if (repositories.isEmpty()) return List.of();
    var selected =
        repositoryIntegrityConfigurationRepository
            .findAssignedByRepositoryIdIn(repositories.stream().map(Repository::getId).toList())
            .stream()
            .collect(
                Collectors.toMap(
                    RepositoryIntegrityConfiguration::getRepositoryId,
                    RepositoryIntegrityConfiguration::getConfiguration));
    return repositories.stream()
        .map(repository -> RepositoryDetails.of(repository, selected.get(repository.getId())))
        .toList();
  }

  public record CreateRepositoryRequest(
      String name,
      String description,
      Locale sourceLocale,
      Boolean checkSLA,
      Set<AssetIntegrityChecker> assetIntegrityCheckers,
      Set<RepositoryLocale> repositoryLocales,
      Mode recommendationMode,
      String configuredTranslateType,
      String configuredRelatedStringsType) {}

  @JsonView(View.Repository.class)
  @RequestMapping(value = "/api/repositories", method = RequestMethod.POST)
  public ResponseEntity<?> createRepository(
      @RequestBody CreateRepositoryRequest request, HttpServletRequest servletRequest) {
    try {
      RecommendationPreference preference =
          RecommendationPreference.from(
              request.recommendationMode(),
              request.configuredTranslateType(),
              request.configuredRelatedStringsType());
      if (preference != null
          && preference.recommendationMode().hasConfiguredPair()
          && !servletRequest.isUserInRole("ADMIN")) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
            .body("Administrator access is required to configure AI translation.");
      }
      Repository created =
          repositoryService.createRepository(
              request.name(),
              request.description(),
              request.sourceLocale(),
              request.checkSLA(),
              request.assetIntegrityCheckers() == null
                  ? Set.of()
                  : request.assetIntegrityCheckers(),
              request.repositoryLocales() == null ? Set.of() : request.repositoryLocales(),
              preference);
      return new ResponseEntity<>(created, HttpStatus.CREATED);
    } catch (IllegalArgumentException e) {
      return ResponseEntity.badRequest().body(e.getMessage());
    } catch (RepositoryNameAlreadyUsedException e) {
      return ResponseEntity.status(HttpStatus.CONFLICT)
          .body("Repository with name [" + request.name() + "] already exists");
    } catch (RepositoryLocaleCreationException e) {
      return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
    }
  }

  /**
   * Imports an entire {@link Repository} given an XLIFF
   *
   * @param repositoryId
   * @param importRepositoryBody
   * @return
   */
  @RequestMapping(
      value = "/api/repositories/{repositoryId}/xliffImport",
      method = RequestMethod.POST)
  public ResponseEntity importRepository(
      @PathVariable Long repositoryId, @RequestBody ImportRepositoryBody importRepositoryBody) {

    logger.info("Importing for repo: [{}]", repositoryId);

    try {
      String normalizedContent =
          NormalizationUtils.normalize(importRepositoryBody.getXliffContent());
      tmImportService.importXLIFF(
          repositoryRepository.getReferenceById(repositoryId),
          normalizedContent,
          importRepositoryBody.isUpdateTM());

      return new ResponseEntity(HttpStatus.CREATED);
    } catch (RuntimeException exception) {
      String msg = "Unable to import: " + exception.getMessage();
      logger.debug(msg, exception);
      return new ResponseEntity(msg, HttpStatus.CONFLICT);
    }
  }

  /**
   * Deletes the repository by the {@link Repository#id}
   *
   * @param repositoryId
   * @return
   */
  @RequestMapping(value = "/api/repositories/{repositoryId}", method = RequestMethod.DELETE)
  public void deleteRepositoryById(@PathVariable Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    logger.info("Deleting repository [{}]", repositoryId);
    Repository repository = repositoryRepository.findById(repositoryId).orElse(null);

    if (repository == null) {
      throw new RepositoryWithIdNotFoundException(repositoryId);
    }

    repositoryService.deleteRepository(repository);
  }

  public record RepositoryPatch(
      String name,
      String description,
      Boolean checkSLA,
      Set<RepositoryLocale> repositoryLocales,
      Set<AssetIntegrityChecker> assetIntegrityCheckers) {}

  @RequestMapping(value = "/api/repositories/{repositoryId}", method = RequestMethod.PATCH)
  public ResponseEntity updateRepository(
      @PathVariable Long repositoryId, @RequestBody RepositoryPatch patch)
      throws RepositoryWithIdNotFoundException {
    logger.info("Updating repository [{}]", repositoryId);
    ResponseEntity result;
    Repository repoToUpdate = repositoryRepository.findById(repositoryId).orElse(null);

    if (repoToUpdate == null) {
      throw new RepositoryWithIdNotFoundException(repositoryId);
    }

    try {
      repositoryService.updateRepository(
          repoToUpdate,
          patch.name(),
          patch.description(),
          patch.checkSLA(),
          patch.repositoryLocales() == null ? Set.of() : patch.repositoryLocales(),
          patch.assetIntegrityCheckers());

      result = new ResponseEntity(HttpStatus.OK);

    } catch (IllegalArgumentException e) {
      return ResponseEntity.badRequest().body(e.getMessage());
    } catch (RepositoryNameAlreadyUsedException e) {
      logger.debug("Cannot create the repository", e);
      result =
          new ResponseEntity(
              "Repository with name [" + patch.name() + "] already exists", HttpStatus.CONFLICT);
    } catch (RepositoryLocaleCreationException e) {
      logger.debug("Cannot create the repository", e);
      result = new ResponseEntity(e.getMessage(), HttpStatus.CONFLICT);
    }

    return result;
  }

  @JsonView(View.BranchSummary.class)
  @RequestMapping(value = "/api/repositories/{repositoryId}/branches", method = RequestMethod.GET)
  public List<Branch> getBranchesOfRepository(
      @PathVariable Long repositoryId,
      @RequestParam(value = "name", required = false) String branchName,
      @RequestParam(value = "deleted", required = false) Boolean deleted,
      @RequestParam(value = "translated", required = false) Boolean translated,
      @RequestParam(value = "createdBefore", required = false) ZonedDateTime createdBefore)
      throws RepositoryWithIdNotFoundException {

    Repository repository = repositoryRepository.findById(repositoryId).orElse(null);
    if (repositoryTokenAccess.isScoped()) {
      repositoryTokenAccess.requireRepository(repository);
    }

    if (repository == null) {
      throw new RepositoryWithIdNotFoundException(repositoryId);
    }

    List<Branch> branches =
        branchRepository.findAll(
            where(ifParamNotNull(nameEquals(branchName)))
                .and(ifParamNotNull(repositoryEquals(repository)))
                .and(ifParamNotNull(deletedEquals(deleted)))
                .and(ifParamNotNull(branchStatisticTranslated(translated)))
                .and(ifParamNotNull((createdBefore(createdBefore)))));

    return branches;
  }

  @RequestMapping(
      value = "/api/repositories/{repositoryId}/branches",
      method = RequestMethod.DELETE)
  public PollableTask deleteBranch(
      @PathVariable(value = "repositoryId") Long repositoryId,
      @RequestParam(value = "branchId") Long branchId) {

    logger.debug("Deleting branch {} in repository {}", repositoryId, branchId);
    PollableFuture pollableFuture = branchService.asyncDeleteBranch(repositoryId, branchId);
    return pollableFuture.getPollableTask();
  }
}
