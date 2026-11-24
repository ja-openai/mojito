package com.box.l10n.mojito.service.integrityconfig;

import com.box.l10n.mojito.entity.IntegrityCheckerConfiguration;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;

@RepositoryRestResource(exported = false)
public interface IntegrityCheckerConfigurationRepository
    extends JpaRepository<IntegrityCheckerConfiguration, Long> {
  List<IntegrityCheckerConfiguration> findAllByOrderByNameAscIdAsc();

  Optional<IntegrityCheckerConfiguration> findByNameIgnoreCase(String name);
}
