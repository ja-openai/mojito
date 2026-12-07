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
    if ((!allowList.isEmpty() && !denyList.isEmpty())
        || (accessToAll && (!allowList.isEmpty() || !denyList.isEmpty()))) {
      throw new IllegalArgumentException("Choose all repositories, an allow list, or a deny list");
    }
  }

  private static Set<Long> repositoryIds(Set<Long> ids) {
    if (ids == null) return Set.of();
    if (ids.stream().anyMatch(id -> id == null || id <= 0)) {
      throw new IllegalArgumentException("Repository IDs must be positive");
    }
    return Set.copyOf(ids);
  }

  public boolean allows(long repositoryId) {
    if (!denyList.isEmpty()) return !denyList.contains(repositoryId);
    return accessToAll || allowList.contains(repositoryId);
  }
}
