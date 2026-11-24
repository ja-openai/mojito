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

  @Parameterized.Parameters(name = "context: {0}, config type: {1}, requested type: {2}")
  public static Collection<Object[]> requestOptions() {
    return Arrays.asList(
        new Object[][] {
          {null, "TRANSLATE", null, "TRANSLATE"},
          {"NONE", "TRANSLATE", null, "TRANSLATE"},
          {"USAGES", "TRANSLATE", null, "TRANSLATE"},
          {"ID_PREFIX", "TRANSLATE", null, "TRANSLATE"},
          {"ASSET", "TRANSLATE", null, "TRANSLATE"},
          {null, "TARGET_ONLY_NEW", null, "TRANSLATE"},
          {null, "TARGET_ONLY_NEW", "TRANSLATE", "TRANSLATE"},
          {null, "TRANSLATE", "TARGET_ONLY_NEW", "TRANSLATE"},
          {null, "TRANSLATE", "WITH_REVIEW", "WITH_REVIEW"},
          {null, "TRANSLATE", "TARGET_ONLY", "TARGET_ONLY"}
        });
  }

  private final String relatedStrings;
  private final String configTranslateType;
  private final String requestedTranslateType;
  private final String expectedTranslateType;

  public RepositoryAiTranslationCommandTest(
      String relatedStrings,
      String configTranslateType,
      String requestedTranslateType,
      String expectedTranslateType) {
    this.relatedStrings = relatedStrings;
    this.configTranslateType = configTranslateType;
    this.requestedTranslateType = requestedTranslateType;
    this.expectedTranslateType = expectedTranslateType;
  }

  @Test
  public void sendsContextChoiceAndCanonicalTranslationType() {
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
                configTranslateType,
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
    if (requestedTranslateType != null) {
      args.addAll(List.of("--translate-type", requestedTranslateType));
    }
    new JCommander(command).parse(args.toArray(String[]::new));
    command.execute();

    ArgumentCaptor<ProtoAiTranslateRequest> request =
        ArgumentCaptor.forClass(ProtoAiTranslateRequest.class);
    verify(command.repositoryAiTranslateClient).translateRepository(request.capture());
    assertThat(request.getValue().repositoryName()).isEqualTo("repository-a");
    assertThat(request.getValue().relatedStringsType()).isEqualTo(relatedStrings);
    assertThat(request.getValue().translateType()).isEqualTo(expectedTranslateType);
    verify(command.commandHelper).waitForPollableTask(10L);
  }
}
