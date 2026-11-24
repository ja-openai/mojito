package com.box.l10n.mojito.cli.command;

import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.cli.console.ConsoleWriter;
import com.box.l10n.mojito.rest.client.RepositoryClient;
import com.box.l10n.mojito.rest.entity.IntegrityChecker;
import com.box.l10n.mojito.rest.entity.IntegrityCheckerType;
import com.box.l10n.mojito.rest.entity.Repository;
import java.util.Set;
import org.junit.Before;
import org.junit.Test;

public class RepoViewIntegrityConfigurationTest {
  private RepoViewCommand command;
  private Repository repository;

  @Before
  public void setUp() throws Exception {
    command = new RepoViewCommand();
    command.nameParam = "sample-repository";
    command.consoleWriter = mock(ConsoleWriter.class, RETURNS_SELF);
    command.repositoryClient = mock(RepositoryClient.class);
    repository = new Repository();
    repository.setId(7L);
    repository.setIntegrityCheckers(
        Set.of(checker("properties", IntegrityCheckerType.MESSAGE_FORMAT)));
    when(command.repositoryClient.getRepositoryByName(command.nameParam)).thenReturn(repository);
  }

  @Test
  public void printsSelectedConfigurationAndEffectiveRulesInsteadOfFallback() throws Exception {
    repository.setIntegrityCheckerConfigurationName("formatjs-monorepo");
    repository.setEffectiveIntegrityCheckers(
        Set.of(checker("json", IntegrityCheckerType.FORMATJS)));
    command.execute();
    verify(command.consoleWriter).a("formatjs-monorepo");
    verify(command.consoleWriter).a("FORMATJS");
    verify(command.consoleWriter, never()).a("MESSAGE_FORMAT");
  }

  @Test
  public void doesNotFallBackWhenSelectedConfigurationIsEmpty() throws Exception {
    repository.setIntegrityCheckerConfigurationName("empty-config");
    repository.setEffectiveIntegrityCheckers(Set.of());
    command.execute();
    verify(command.consoleWriter).a("Integrity checkers --> None");
    verify(command.consoleWriter, never()).a("MESSAGE_FORMAT");
  }

  @Test
  public void preservesOlderServerDisplayWithoutMetadata() throws Exception {
    command.execute();
    verify(command.consoleWriter).a("MESSAGE_FORMAT");
    verify(command.consoleWriter, never()).a("Integrity checker configuration --> ");
  }

  private static IntegrityChecker checker(String extension, IntegrityCheckerType type) {
    var checker = new IntegrityChecker();
    checker.setAssetExtension(extension);
    checker.setIntegrityCheckerType(type);
    return checker;
  }
}
