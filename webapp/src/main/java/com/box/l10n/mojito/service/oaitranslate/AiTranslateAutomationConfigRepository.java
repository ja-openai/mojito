package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity;
import jakarta.persistence.LockModeType;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;

@RepositoryRestResource(exported = false)
public interface AiTranslateAutomationConfigRepository
    extends JpaRepository<AiTranslateAutomationConfigEntity, Long> {
  List<AiTranslateAutomationConfigEntity> findAllByOrderByIdAsc();

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select config from AiTranslateAutomationConfigEntity config")
  List<AiTranslateAutomationConfigEntity> findAllForUpdate();
}
