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
import java.util.Arrays;
import java.util.Collection;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.mockito.ArgumentCaptor;

@RunWith(Parameterized.class)
public class RepositoryAiTranslationCommandTest {

  @Parameterized.Parameters(name = "related strings: {0}")
  public static Collection<Object[]> relatedStringsModes() {
    return Arrays.asList(new Object[][] {{null}, {"NONE"}, {"USAGES"}, {"ID_PREFIX"}, {"ASSET"}});
  }

  private final String relatedStrings;

  public RepositoryAiTranslationCommandTest(String relatedStrings) {
    this.relatedStrings = relatedStrings;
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

    String[] args =
        relatedStrings == null
            ? new String[] {"--repository", "repository-a"}
            : new String[] {"--repository", "repository-a", "--related-strings", relatedStrings};
    new JCommander(command).parse(args);
    command.execute();

    ArgumentCaptor<ProtoAiTranslateRequest> request =
        ArgumentCaptor.forClass(ProtoAiTranslateRequest.class);
    verify(command.repositoryAiTranslateClient).translateRepository(request.capture());
    assertThat(request.getValue().repositoryName()).isEqualTo("repository-a");
    assertThat(request.getValue().relatedStringsType()).isEqualTo(relatedStrings);
    verify(command.commandHelper).waitForPollableTask(10L);
  }
}
