package com.box.l10n.mojito.cli.command.param;

import com.beust.jcommander.IStringConverter;
import com.beust.jcommander.ParameterException;
import com.box.l10n.mojito.security.RepositoryAccess;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

public class RepositoryAccessConverter implements IStringConverter<RepositoryAccess> {
  @Override
  public RepositoryAccess convert(String value) {
    if ("all".equals(value)) return new RepositoryAccess(true, Set.of());
    if ("none".equals(value)) return new RepositoryAccess(false, Set.of());
    try {
      return new RepositoryAccess(
          false,
          Arrays.stream(value.split(",", -1))
              .map(String::trim)
              .map(Long::valueOf)
              .collect(Collectors.toSet()));
    } catch (IllegalArgumentException invalid) {
      throw new ParameterException("Use all, none, or comma-separated positive repository IDs");
    }
  }
}
