package com.box.l10n.mojito.service.oaitranslate;

import java.time.ZonedDateTime;

public record AiTranslateTextUnitAttemptLineageRow(
    Long id,
    ZonedDateTime createdDate,
    ZonedDateTime lastModifiedDate,
    Long tmTextUnitId,
    String tmTextUnitName,
    Long tmTextUnitVariantId,
    String localeBcp47Tag,
    Long repositoryId,
    String repositoryName,
    Long pollableTaskId,
    Long aiTranslateRunId,
    String requestGroupId,
    String translateType,
    String model,
    String status,
    String completionId,
    String requestPayloadBlobName,
    String responsePayloadBlobName,
    String errorMessage) {

  static final String SELECT_FROM =
      """
      select new com.box.l10n.mojito.service.oaitranslate.AiTranslateTextUnitAttemptLineageRow(
        attempt.id,
        attempt.createdDate,
        attempt.lastModifiedDate,
        tmTextUnit.id,
        tmTextUnit.name,
        tmTextUnitVariant.id,
        locale.bcp47Tag,
        repository.id,
        repository.name,
        pollableTask.id,
        aiTranslateRun.id,
        attempt.requestGroupId,
        attempt.translateType,
        attempt.model,
        attempt.status,
        attempt.completionId,
        attempt.requestPayloadBlobName,
        attempt.responsePayloadBlobName,
        attempt.errorMessage
      )
      from AiTranslateTextUnitAttempt attempt
      join attempt.tmTextUnit tmTextUnit
      join tmTextUnit.asset asset
      join asset.repository repository
      join attempt.locale locale
      join attempt.pollableTask pollableTask
      left join attempt.aiTranslateRun aiTranslateRun
      left join attempt.tmTextUnitVariant tmTextUnitVariant
      """;
}
