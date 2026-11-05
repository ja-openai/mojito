package com.box.l10n.mojito.service.assetExtraction;

import com.box.l10n.mojito.entity.AssetTextUnitToTMTextUnit;
import com.box.l10n.mojito.entity.Branch;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.transaction.annotation.Transactional;

/**
 * @author aloison
 */
@RepositoryRestResource(exported = false)
public interface AssetTextUnitToTMTextUnitRepository
    extends JpaRepository<AssetTextUnitToTMTextUnit, Long> {

  @Transactional
  int deleteByAssetExtractionId(Long assetExtractionId);

  void deleteByAssetTextUnitId(Long assetTextUnitId);

  @Modifying
  @Query(
      """
      delete from AssetTextUnitToTMTextUnit map
      where map.assetTextUnit.id in :assetTextUnitIds
      """)
  int deleteByAssetTextUnitIdIn(@Param("assetTextUnitIds") List<Long> assetTextUnitIds);

  @Query(
      """
      select atuttu.tmTextUnit.id from AssetTextUnitToTMTextUnit atuttu
      inner join atuttu.assetExtraction ae
      inner join ae.assetExtractionByBranches aec
      where aec.branch = ?1
      """)
  List<Long> findByBranch(Branch branch);

  @Query(
      """
      select atuttu.tmTextUnit.id from AssetTextUnitToTMTextUnit atuttu
      inner join atuttu.assetExtraction ae
      inner join ae.assetExtractionByBranches aec
      where aec.branch.name = ?1
      """)
  List<Long> findByBranchName(String branchName);

  record UsedMapping(
      Long tmTextUnitId, Long assetTextUnitId, Integer contextPosition, boolean doNotTranslate) {}

  @Query(
      """
      select new com.box.l10n.mojito.service.assetExtraction.AssetTextUnitToTMTextUnitRepository$UsedMapping(
        m.tmTextUnit.id, m.assetTextUnit.id, m.assetTextUnit.contextPosition, m.assetTextUnit.doNotTranslate)
      from AssetTextUnitToTMTextUnit m
      where m.assetExtraction.id = ?1
      """)
  Set<UsedMapping> findUsedMappingsByAssetExtractionId(Long assetExtractionId);

  @Query(
      """
      select atuttu.tmTextUnit.id
      from AssetTextUnitToTMTextUnit atuttu
      where atuttu.assetExtraction.id = ?1 and atuttu.assetTextUnit.id = ?2
      """)
  Optional<Long> findTmTextUnitId(long assetExtractionId, long assetTextUnitId);
}
