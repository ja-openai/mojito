package com.box.l10n.mojito.service.translation.sourcechange;

import com.box.l10n.mojito.entity.SourceChangeReceipt;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;

@RepositoryRestResource(exported = false)
public interface SourceChangeReceiptRepository extends JpaRepository<SourceChangeReceipt, Long> {
  Optional<SourceChangeReceipt> findByImportIdAndItemId(String importId, String itemId);

  @Query(
      "select count(r) from SourceChangeReceipt r where r.importId = :importId"
          + " and r.itemId not like concat(:prefix, '%')")
  long countByImportIdAndItemIdNotStartingWith(
      @Param("importId") String importId, @Param("prefix") String prefix);

  List<SourceChangeReceipt> findByImportIdAndItemIdIn(String importId, List<String> itemIds);
}
