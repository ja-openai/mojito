package com.box.l10n.mojito.service.translation.sourcechange;

import static org.assertj.core.api.Assertions.assertThat;

import com.box.l10n.mojito.Application;
import com.box.l10n.mojito.entity.SourceChangeReceipt;
import jakarta.persistence.Entity;
import java.util.Arrays;
import java.util.LinkedHashSet;
import org.junit.Test;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.domain.EntityScanPackages;
import org.springframework.boot.autoconfigure.domain.EntityScanner;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;

/**
 * Uses the application's actual entity roots without starting the application or external services.
 */
public class SourceChangeEntityDiscoveryTest {
  @Test
  public void receiptIsDiscoveredByProductionEntityScan() throws ClassNotFoundException {
    EntityScan scan =
        AnnotatedElementUtils.findMergedAnnotation(Application.class, EntityScan.class);
    assertThat(scan).isNotNull();
    var packages = new LinkedHashSet<>(Arrays.asList(scan.basePackages()));
    Arrays.stream(scan.basePackageClasses()).map(Class::getPackageName).forEach(packages::add);
    if (packages.isEmpty()) packages.add(Application.class.getPackageName());
    try (var context = new GenericApplicationContext()) {
      EntityScanPackages.register(context, packages);
      context.refresh();
      assertThat(new EntityScanner(context).scan(Entity.class)).contains(SourceChangeReceipt.class);
    }
  }
}
