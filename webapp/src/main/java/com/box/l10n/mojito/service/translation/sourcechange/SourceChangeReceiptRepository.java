package com.box.l10n.mojito.service.translation.sourcechange;

import com.box.l10n.mojito.entity.SourceChangeReceipt;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;

@RepositoryRestResource(exported = false)
public interface SourceChangeReceiptRepository extends JpaRepository<SourceChangeReceipt, Long> {
  Optional<SourceChangeReceipt> findByImportIdAndItemId(String importId, String itemId);
}
