package com.box.l10n.mojito.security;

import java.io.Serializable;
import java.util.Set;

public record RepositoryAccess(boolean accessToAll, Set<Long> allowList) implements Serializable {
  public RepositoryAccess {
    allowList = allowList == null ? Set.of() : Set.copyOf(allowList);
    if (accessToAll && !allowList.isEmpty()) {
      throw new IllegalArgumentException("Choose all repositories or an explicit allow list");
    }
    if (allowList.stream().anyMatch(id -> id <= 0)) {
      throw new IllegalArgumentException("Repository IDs must be positive");
    }
  }

  public boolean allows(long repositoryId) {
    return accessToAll || allowList.contains(repositoryId);
  }
}
