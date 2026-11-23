package com.box.l10n.mojito.service.repository;

import com.box.l10n.mojito.entity.GlobalSettings;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;

@RepositoryRestResource(exported = false)
public interface GlobalSettingsRepository extends JpaRepository<GlobalSettings, Long> {

  // A global save waits for membership edits; edits to different repositories can proceed together.
  @Lock(LockModeType.PESSIMISTIC_READ)
  @Query("select settings from GlobalSettings settings where settings.id = 1")
  GlobalSettings readForMembershipChange();

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select settings from GlobalSettings settings where settings.id = 1")
  GlobalSettings lockForTranslationLocaleChange();
}
