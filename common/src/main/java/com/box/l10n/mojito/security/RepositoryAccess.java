package com.box.l10n.mojito.security;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.io.Serializable;
import java.util.Set;

@JsonIgnoreProperties(ignoreUnknown = true)
public record RepositoryAccess(
    boolean accessToAll,
    Set<Long> allowList,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) Set<Long> denyList)
    implements Serializable {
  public RepositoryAccess(boolean accessToAll, Set<Long> allowList) {
    this(accessToAll, allowList, Set.of());
  }

  public RepositoryAccess {
    allowList = repositoryIds(allowList);
    denyList = repositoryIds(denyList);
  }

  private static Set<Long> repositoryIds(Set<Long> ids) {
    if (ids == null) return Set.of();
    if (ids.stream().anyMatch(id -> id == null || id <= 0)) {
      throw new IllegalArgumentException("Repository IDs must be positive");
    }
    return Set.copyOf(ids);
  }

  public boolean allows(long repositoryId) {
    // Stored grants may combine rules. Denials win and an allow list always limits the scope.
    if (denyList.contains(repositoryId)) return false;
    if (!allowList.isEmpty()) return allowList.contains(repositoryId);
    // A deny-only grant has always meant all other repositories, including future ones.
    return accessToAll || !denyList.isEmpty();
  }
}
