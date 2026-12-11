package com.box.l10n.mojito.security;

import com.box.l10n.mojito.entity.PollableTask;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.service.asset.AssetRepository;
import com.box.l10n.mojito.service.asset.DeleteAssetsOfBranchJob;
import com.box.l10n.mojito.service.asset.VirtualTextUnitBatchUpdateJob;
import com.box.l10n.mojito.service.branch.BranchRepository;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.tm.GenerateLocalizedAssetJob;
import com.box.l10n.mojito.service.tm.GenerateMultiLocalizedAssetJob;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

@Service
public class RepositoryTokenAccess {
  private static final String ROLE = Role.ROLE_USER_PUSH_PULL_BY_REPO.name();
  private static final Set<String> EXPORT_TASKS =
      Set.of(
          GenerateLocalizedAssetJob.class.getName(),
          GenerateMultiLocalizedAssetJob.class.getName());
  private static final Set<String> SOURCE_TASKS =
      Set.of(
          "addOrUpdateAssetAndProcessIfNeeded",
          DeleteAssetsOfBranchJob.class.getName(),
          VirtualTextUnitBatchUpdateJob.class.getName());

  @Autowired AssetRepository assetRepository;
  @Autowired RepositoryRepository repositoryRepository;
  @Autowired BranchRepository branchRepository;

  /** A scoped role remains a service account even when no repositories have been granted. */
  public static boolean isRepositoryAccount(User user) {
    return user.getRepositoryAccess() != null || hasRole(user);
  }

  static boolean hasRole(User user) {
    return user.getAuthorities().stream().anyMatch(a -> ROLE.equals(a.getAuthority()));
  }

  public boolean isScoped() {
    return hasRole(SecurityContextHolder.getContext().getAuthentication());
  }

  static boolean hasRole(Authentication authentication) {
    return authentication != null
        && authentication.getAuthorities().stream().anyMatch(a -> ROLE.equals(a.getAuthority()));
  }

  private User caller() {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    if (!(auth instanceof WebSecurityJWTConfig.StatelessAuthenticationToken token)) {
      throw denied();
    }
    return token.userDetails.getUser();
  }

  private static AccessDeniedException denied() {
    return new AccessDeniedException("Repository service token access denied");
  }

  private void requireGrant(Long repositoryId) {
    RepositoryAccess grant = caller().getRepositoryAccess();
    if (repositoryId == null || grant == null || !grant.allows(repositoryId)) {
      throw denied();
    }
  }

  public void requireRepository(Repository repository) {
    if (repository == null || Boolean.TRUE.equals(repository.getDeleted())) throw denied();
    requireGrant(repository.getId());
  }

  public void requireRepository(Long repositoryId) {
    requireGrant(repositoryId);
    if (!repositoryRepository.existsByIdAndDeletedFalse(repositoryId)) throw denied();
  }

  public void requireBranch(Long repositoryId, Long branchId) {
    requireRepository(repositoryId);
    if (branchId != null
        && !Objects.equals(repositoryId, branchRepository.findActiveRepositoryId(branchId))) {
      throw denied();
    }
  }

  public void requireAsset(long assetId) {
    requireGrant(assetRepository.findActiveRepositoryId(assetId, false));
  }

  public void requireVirtualAsset(long assetId) {
    requireGrant(assetRepository.findActiveRepositoryId(assetId, true));
  }

  public void requireCleanup(Long branchId, Set<Long> ids) {
    Long repositoryId = branchId == null ? null : branchRepository.findActiveRepositoryId(branchId);
    requireRepository(repositoryId);
    if (ids == null
        || ids.isEmpty()
        || assetRepository.countCleanupAssets(repositoryId, branchId, ids) != ids.size()) {
      throw denied();
    }
  }

  public void requireExport(long assetId, String pullRunName) {
    if (pullRunName != null) {
      throw denied();
    }
    requireAsset(assetId);
  }

  public void requireTask(PollableTask task, boolean output) {
    PollableTask root = task.getParentTask() == null ? task : task.getParentTask();
    if (root.getCreatedByUser() == null
        || !caller().getId().equals(root.getCreatedByUser().getId())
        || !(EXPORT_TASKS.contains(root.getName()) || SOURCE_TASKS.contains(root.getName()))
        || (output
            && !(EXPORT_TASKS.contains(root.getName()) && EXPORT_TASKS.contains(task.getName())))) {
      throw denied();
    }
  }
}
