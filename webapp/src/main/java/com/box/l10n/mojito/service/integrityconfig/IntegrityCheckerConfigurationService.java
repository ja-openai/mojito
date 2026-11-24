package com.box.l10n.mojito.service.integrityconfig;

import com.box.l10n.mojito.entity.AssetIntegrityChecker;
import com.box.l10n.mojito.entity.IntegrityCheckerConfiguration;
import com.box.l10n.mojito.entity.IntegrityCheckerConfiguration.Rule;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryIntegrityConfiguration;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.service.assetintegritychecker.AssetIntegrityCheckerRepository;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IntegrityCheckerConfigurationService {
  private static final Pattern INVALID_EXTENSION = Pattern.compile("[.*?/\\\\\\s]");
  private static final Comparator<Rule> RULE_ORDER =
      Comparator.comparing(Rule::assetExtension)
          .thenComparing(rule -> rule.integrityCheckerType().name());

  private final IntegrityCheckerConfigurationRepository integrityCheckerConfigurationRepository;
  private final RepositoryIntegrityConfigurationRepository
      repositoryIntegrityConfigurationRepository;
  private final AssetIntegrityCheckerRepository assetIntegrityCheckerRepository;
  private final RepositoryRepository repositoryRepository;

  public IntegrityCheckerConfigurationService(
      IntegrityCheckerConfigurationRepository integrityCheckerConfigurationRepository,
      RepositoryIntegrityConfigurationRepository repositoryIntegrityConfigurationRepository,
      AssetIntegrityCheckerRepository assetIntegrityCheckerRepository,
      RepositoryRepository repositoryRepository) {
    this.integrityCheckerConfigurationRepository = integrityCheckerConfigurationRepository;
    this.repositoryIntegrityConfigurationRepository = repositoryIntegrityConfigurationRepository;
    this.assetIntegrityCheckerRepository = assetIntegrityCheckerRepository;
    this.repositoryRepository = repositoryRepository;
  }

  public record Configuration(Long id, String name, List<Rule> rules, List<Long> repositoryIds) {
    static Configuration of(IntegrityCheckerConfiguration configuration, List<Long> repositoryIds) {
      return new Configuration(
          configuration.getId(), configuration.getName(), configuration.getRules(), repositoryIds);
    }
  }

  public record RepositorySelection(
      IntegrityCheckerConfiguration configuration, List<Rule> localRules) {}

  @Transactional(readOnly = true)
  public List<Configuration> configurations() {
    var repositoryIds = repositoryIdsByConfiguration(null);
    return integrityCheckerConfigurationRepository.findAllByOrderByNameAscIdAsc().stream()
        .map(
            configuration ->
                Configuration.of(
                    configuration, repositoryIds.getOrDefault(configuration.getId(), List.of())))
        .toList();
  }

  private Map<Long, List<Long>> repositoryIdsByConfiguration(Long configurationId) {
    return repositoryIntegrityConfigurationRepository
        .findActiveAssignments(configurationId)
        .stream()
        .collect(
            Collectors.groupingBy(
                RepositoryIntegrityConfigurationRepository.Assignment::getConfigurationId,
                Collectors.mapping(
                    RepositoryIntegrityConfigurationRepository.Assignment::getRepositoryId,
                    Collectors.toList())));
  }

  @Transactional
  public Configuration save(Long id, String name, List<Rule> rules) {
    if (name == null || name.isBlank() || name.trim().length() > 120) {
      throw new IllegalArgumentException("Configuration name must contain 1 to 120 characters");
    }
    String normalizedName = name.trim();
    if (integrityCheckerConfigurationRepository
        .findByNameIgnoreCase(normalizedName)
        .filter(existing -> !Objects.equals(existing.getId(), id))
        .isPresent()) {
      throw new IllegalArgumentException("Configuration name is already in use");
    }
    if (rules == null) {
      throw new IllegalArgumentException("Provide the integrity checker rules");
    }
    for (Rule rule : rules) {
      if (rule == null
          || rule.assetExtension() == null
          || rule.integrityCheckerType() == null
          || rule.assetExtension().length() > 255
          || INVALID_EXTENSION.matcher(rule.assetExtension()).find()) {
        throw new IllegalArgumentException(
            "Use a file extension without dots, wildcards, slashes, or whitespace. An empty extension matches extensionless assets.");
      }
    }
    var configuration = id == null ? new IntegrityCheckerConfiguration() : requireConfiguration(id);
    configuration.setName(normalizedName);
    configuration.setRules(rules.stream().distinct().sorted(RULE_ORDER).toList());
    configuration = integrityCheckerConfigurationRepository.save(configuration);
    return Configuration.of(
        configuration,
        id == null ? List.of() : repositoryIdsByConfiguration(id).getOrDefault(id, List.of()));
  }

  @Transactional(readOnly = true)
  public RepositorySelection getSettings(Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    Repository repository = requireRepository(repositoryId);
    return selection(
        repository,
        repositoryIntegrityConfigurationRepository
            .findSelectedConfiguration(repositoryId)
            .orElse(null));
  }

  @Transactional
  public RepositorySelection updateSelection(Long repositoryId, Long configurationId)
      throws RepositoryWithIdNotFoundException {
    Repository repository = requireRepository(repositoryId);
    var configuration = configurationId == null ? null : requireConfiguration(configurationId);
    var assignment = repositoryIntegrityConfigurationRepository.findById(repositoryId).orElse(null);
    if (assignment != null) {
      assignment.setConfiguration(configuration);
    } else if (configuration != null) {
      assignment = new RepositoryIntegrityConfiguration();
      assignment.setRepositoryId(repositoryId);
      assignment.setConfiguration(configuration);
      repositoryIntegrityConfigurationRepository.save(assignment);
    }
    return selection(repository, configuration);
  }

  private RepositorySelection selection(
      Repository repository, IntegrityCheckerConfiguration configuration) {
    return new RepositorySelection(
        configuration, localRules(assetIntegrityCheckerRepository.findByRepository(repository)));
  }

  public static List<Rule> localRules(Collection<AssetIntegrityChecker> checkers) {
    return checkers.stream()
        .map(checker -> new Rule(checker.getAssetExtension(), checker.getIntegrityCheckerType()))
        .distinct()
        .sorted(RULE_ORDER)
        .toList();
  }

  private Repository requireRepository(Long id) throws RepositoryWithIdNotFoundException {
    return repositoryRepository
        .findNoGraphById(id)
        .filter(repository -> !Boolean.TRUE.equals(repository.getDeleted()))
        .orElseThrow(() -> new RepositoryWithIdNotFoundException(id));
  }

  private IntegrityCheckerConfiguration requireConfiguration(Long id) {
    return integrityCheckerConfigurationRepository
        .findById(id)
        .orElseThrow(
            () -> new IllegalArgumentException("Integrity checker configuration does not exist"));
  }
}
