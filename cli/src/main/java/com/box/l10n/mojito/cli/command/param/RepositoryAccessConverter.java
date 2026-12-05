package com.box.l10n.mojito.cli.command.param;

import com.beust.jcommander.IStringConverter;
import com.beust.jcommander.ParameterException;
import com.box.l10n.mojito.security.RepositoryAccess;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

public class RepositoryAccessConverter implements IStringConverter<RepositoryAccess> {
  private static final String ALL_EXCEPT = "all-except:";

  @Override
  public RepositoryAccess convert(String value) {
    if ("all".equals(value)) return new RepositoryAccess(true, Set.of());
    if ("none".equals(value)) return new RepositoryAccess(false, Set.of());
    try {
      boolean useDenyList = value.startsWith(ALL_EXCEPT);
      String list = useDenyList ? value.substring(ALL_EXCEPT.length()) : value;
      Set<Long> ids =
          Arrays.stream(list.split(",", -1))
              .map(String::trim)
              .map(Long::valueOf)
              .collect(Collectors.toSet());
      return useDenyList
          ? new RepositoryAccess(false, Set.of(), ids)
          : new RepositoryAccess(false, ids);
    } catch (IllegalArgumentException invalid) {
      throw new ParameterException("Use all, none, a list of positive IDs, or all-except:<IDs>");
    }
  }
}
