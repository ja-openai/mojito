package com.box.l10n.mojito.service.repository;

import com.box.l10n.mojito.entity.GlobalSettings;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;

@RepositoryRestResource(exported = false)
public interface GlobalSettingsRepository extends JpaRepository<GlobalSettings, Long> {}
