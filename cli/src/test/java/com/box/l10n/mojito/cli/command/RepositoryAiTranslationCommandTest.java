package com.box.l10n.mojito.cli.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.beust.jcommander.JCommander;
import com.box.l10n.mojito.cli.console.ConsoleWriter;
import com.box.l10n.mojito.rest.client.RepositoryAiTranslateClient;
import com.box.l10n.mojito.rest.client.RepositoryAiTranslateClient.ProtoAiTranslateConfigResponse;
import com.box.l10n.mojito.rest.client.RepositoryAiTranslateClient.ProtoAiTranslateRequest;
import com.box.l10n.mojito.rest.client.RepositoryAiTranslateClient.ProtoAiTranslateResponse;
import com.box.l10n.mojito.rest.entity.PollableTask;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.mockito.ArgumentCaptor;

@RunWith(Parameterized.class)
public class RepositoryAiTranslationCommandTest {

  @Parameterized.Parameters(name = "related strings: {0}, translation mode: {1}")
  public static Collection<Object[]> relatedStringsModes() {
    return Arrays.asList(
        new Object[][] {
          {null, null},
          {"NONE", null},
          {"USAGES", "TARGET_ONLY_NEW"},
          {"ID_PREFIX", null},
          {"ASSET", "TARGET_ONLY_DOCUMENT_V1"}
        });
  }

  private final String relatedStrings;
  private final String translateType;

  public RepositoryAiTranslationCommandTest(String relatedStrings, String translateType) {
    this.relatedStrings = relatedStrings;
    this.translateType = translateType;
  }

  @Test
  public void sendsContextChoiceWithoutReplacingRepositoryDefaultWithGlobalDefault() {
    RepositoryAiTranslationCommand command = new RepositoryAiTranslationCommand();
    command.consoleWriter = mock(ConsoleWriter.class, RETURNS_SELF);
    command.commandHelper = mock(CommandHelper.class);
    command.repositoryAiTranslateClient = mock(RepositoryAiTranslateClient.class);
    when(command.repositoryAiTranslateClient.getConfig())
        .thenReturn(
            new ProtoAiTranslateConfigResponse(
                "test-model",
                "medium",
                "low",
                "USAGES",
                "TARGET_ONLY_NEW",
                "FOR_TRANSLATION",
                "REVIEW_NEEDED"));
    PollableTask pollableTask = new PollableTask();
    pollableTask.setId(10L);
    when(command.repositoryAiTranslateClient.translateRepository(any()))
        .thenReturn(new ProtoAiTranslateResponse(pollableTask));

    List<String> args = new ArrayList<>(List.of("--repository", "repository-a"));
    if (relatedStrings != null) {
      args.addAll(List.of("--related-strings", relatedStrings));
    }
    if (translateType != null) {
      args.addAll(List.of("--translate-type", translateType));
    }
    new JCommander(command).parse(args.toArray(String[]::new));
    command.execute();

    ArgumentCaptor<ProtoAiTranslateRequest> request =
        ArgumentCaptor.forClass(ProtoAiTranslateRequest.class);
    verify(command.repositoryAiTranslateClient).translateRepository(request.capture());
    assertThat(request.getValue().repositoryName()).isEqualTo("repository-a");
    assertThat(request.getValue().relatedStringsType()).isEqualTo(relatedStrings);
    assertThat(request.getValue().translateType())
        .isEqualTo(translateType == null ? "TARGET_ONLY_NEW" : translateType);
    verify(command.commandHelper).waitForPollableTask(10L);
  }
}
