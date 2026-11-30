package com.box.l10n.mojito.cli.command;

import com.beust.jcommander.Parameter;
import com.beust.jcommander.Parameters;
import java.util.List;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

@Component
@Scope("prototype")
@Parameters(
    commandNames = {"source-change-export"},
    commandDescription =
        "Export source strings and translations as an editable source-change bundle")
public class SourceChangeExportCommand extends SourceChangeBundleCommandSupport {

  @Parameter(
      names = {"--text-unit-ids"},
      variableArity = true,
      required = true,
      description = "Source text-unit IDs from search, separated by spaces or commas")
  List<Long> textUnitIdsParam;

  @Parameter(
      names = {"--locales", "-l"},
      variableArity = true,
      description = "Target locale tags; omit to include configured target locales")
  List<String> localesParam;

  @Override
  protected void execute() {
    if (textUnitIdsParam == null
        || textUnitIdsParam.isEmpty()
        || textUnitIdsParam.stream().anyMatch(id -> id == null || id <= 0)) {
      throw new CommandException("--text-unit-ids must contain positive source text-unit IDs");
    }
    writeJson(sourceChangeBundleClient.export(textUnitIdsParam, localesParam));
  }
}
