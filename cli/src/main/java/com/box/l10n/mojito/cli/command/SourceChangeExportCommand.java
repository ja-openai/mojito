package com.box.l10n.mojito.cli.command;

import com.beust.jcommander.Parameter;
import com.beust.jcommander.Parameters;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeBundle;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

@Component
@Scope("prototype")
@Parameters(
    commandNames = {"source-change-export"},
    commandDescription =
        "Export source strings and translations as an editable source-change bundle")
public class SourceChangeExportCommand extends SourceChangeBundleCommandSupport {

  @Autowired SourceChangeBundleReader sourceChangeBundleReader;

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
    if (textUnitIdsParam.size() > 100
        || new HashSet<>(textUnitIdsParam).size() != textUnitIdsParam.size())
      throw new CommandException("--text-unit-ids accepts up to 100 distinct source IDs");
    var items =
        sourceChangeBundleReader.readItems(
            textUnitIdsParam, localesParam, UnaryOperator.identity());
    writeJson(new SourceChangeBundle(UUID.randomUUID().toString(), true, items));
  }
}
