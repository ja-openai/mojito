package com.box.l10n.mojito.cli.command.param;

import com.beust.jcommander.Parameter;
import com.beust.jcommander.Parameters;
import com.box.l10n.mojito.cli.command.CommandException;
import com.box.l10n.mojito.security.RepositoryAccess;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** One repository grant, shared by user-create and user-update. */
@Parameters(separators = "=")
public class RepositoryAccessOptions {
  @Parameter(names = "--repository-access", description = "Use null to remove the repository grant")
  private String reset;

  @Parameter(
      names = "--repository-access-allow-all",
      arity = 1,
      description = "Grant access to every repository (true) or none (false)")
  private Boolean allowAll;

  @Parameter(
      names = "--repository-access-allow",
      description = "Allow only these comma-separated repository IDs")
  private String allow;

  @Parameter(
      names = "--repository-access-deny",
      description = "Allow all repositories except these comma-separated repository IDs")
  private String deny;

  public boolean isSpecified() {
    return reset != null || allowAll != null || allow != null || deny != null;
  }

  public RepositoryAccess grant() {
    if (!isSpecified()) {
      return null;
    }
    if (Stream.of(reset, allowAll, allow, deny).filter(Objects::nonNull).count() > 1) {
      throw new CommandException("Specify only one repository access option");
    }
    if (reset != null) {
      if (!"null".equals(reset)) {
        throw new CommandException("Use --repository-access null to remove the grant");
      }
      return null;
    }
    try {
      return new RepositoryAccess(Boolean.TRUE.equals(allowAll), ids(allow), ids(deny));
    } catch (NumberFormatException invalid) {
      throw new CommandException("Use comma-separated positive repository IDs");
    } catch (IllegalArgumentException invalid) {
      throw new CommandException(invalid.getMessage());
    }
  }

  private static Set<Long> ids(String value) {
    if (value == null) return Set.of();
    return Arrays.stream(value.split(",", -1))
        .map(String::trim)
        .map(Long::valueOf)
        .collect(Collectors.toSet());
  }
}
