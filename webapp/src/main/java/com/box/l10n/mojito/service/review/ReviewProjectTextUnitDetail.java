package com.box.l10n.mojito.service.review;

import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.review.ReviewProjectTextUnitDecision.DecisionState;
import java.time.ZonedDateTime;

public record ReviewProjectTextUnitDetail(
    Long reviewProjectTextUnitId,
    Long tmTextUnitId,
    String tmTextUnitName,
    String tmTextUnitContent,
    String tmTextUnitComment,
    ZonedDateTime tmTextUnitCreatedDate,
    Integer tmTextUnitWordCount,
    String assetPath,
    Long repositoryId,
    String repositoryName,
    Long baselineTmTextUnitVariantId,
    String baselineTmTextUnitVariantContent,
    TMTextUnitVariant.Status baselineTmTextUnitVariantStatus,
    Boolean baselineTmTextUnitVariantIncludedInLocalizedFile,
    String baselineTmTextUnitVariantComment,
    Long currentTmTextUnitVariantId,
    String currentTmTextUnitVariantContent,
    TMTextUnitVariant.Status currentTmTextUnitVariantStatus,
    Boolean currentTmTextUnitVariantIncludedInLocalizedFile,
    String currentTmTextUnitVariantComment,
    Long decisionVariantId,
    String decisionVariantContent,
    TMTextUnitVariant.Status decisionVariantStatus,
    Boolean decisionVariantIncludedInLocalizedFile,
    String decisionVariantComment,
    Long reviewedTmTextUnitVariantId,
    String decisionNotes,
    DecisionState decisionState,
    ZonedDateTime decisionLastModifiedDate,
    String decisionLastModifiedByUsername,
    Long termIndexCandidateId,
    Long targetGlossaryId,
    String targetGlossaryName,
    Long decisionId,
    Long decisionVersion) {

  static final String SELECT_FROM =
      """
      select new com.box.l10n.mojito.service.review.ReviewProjectTextUnitDetail(
        rptu.id,
        ttu.id,
        ttu.name,
        ttu.content,
        ttu.comment,
        ttu.createdDate,
        ttu.wordCount,
        asset.path,
        repo.id,
        repo.name,
        ttuv.id,
        ttuv.content,
        ttuv.status,
        ttuv.includedInLocalizedFile,
        ttuv.comment,
        currentTtuv.id,
        currentTtuv.content,
        currentTtuv.status,
        currentTtuv.includedInLocalizedFile,
        currentTtuv.comment,
        decisionTtuv.id,
        decisionTtuv.content,
        decisionTtuv.status,
        decisionTtuv.includedInLocalizedFile,
        decisionTtuv.comment,
        rptud.reviewedVariant.id,
        rptud.notes,
        rptud.decisionState,
        rptud.lastModifiedDate,
        decisionModifiedBy.username,
        termIndexCandidate.id,
        targetGlossary.id,
        targetGlossary.name,
        rptud.id,
        rptud.version
      )
      from ReviewProjectTextUnit rptu
      join rptu.reviewProject rp
      join rptu.tmTextUnit ttu
      join ttu.asset asset
      join asset.repository repo
      left join rptu.termIndexCandidate termIndexCandidate
      left join rptu.targetGlossary targetGlossary
      left join rptu.tmTextUnitVariant ttuv
      left join TMTextUnitCurrentVariant ttucv
        on ttucv.tmTextUnit = ttu
       and ttucv.locale = rp.locale
      left join ttucv.tmTextUnitVariant currentTtuv
      left join ReviewProjectTextUnitDecision rptud
        on rptud.reviewProjectTextUnit = rptu
      left join rptud.lastModifiedByUser decisionModifiedBy
      left join rptud.decisionVariant decisionTtuv
      """;
}
