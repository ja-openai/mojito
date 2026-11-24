package com.box.l10n.mojito.service.tm;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

public class TranslationUpdatePolicyMigrationTest {
  @Test
  public void existingAndUntranslatedRowsDefaultToNormalWithoutRewritingHistory() {
    var source =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:update-policy-" + UUID.randomUUID() + ";sql.syntax_mys=true",
            "sa",
            "");
    var jdbc = new JdbcTemplate(source);
    try {
      jdbc.execute(
          "create table tm_text_unit_current_variant (id bigint primary key, tm_text_unit_variant_id bigint)");
      jdbc.execute("create table tm_text_unit_current_variant_aud (id bigint, rev integer)");
      jdbc.update("insert into tm_text_unit_current_variant values (1, 9), (2, null)");
      jdbc.update("insert into tm_text_unit_current_variant_aud values (1, 1)");
      new ResourceDatabasePopulator(
              new ClassPathResource("db/migration/V137__Translation_Update_Policy.sql"))
          .execute(source);
      assertThat(
              jdbc.queryForList(
                  "select update_policy from tm_text_unit_current_variant order by id",
                  String.class))
          .containsExactly("NORMAL", "NORMAL");
      assertThat(
              jdbc.queryForObject(
                  "select update_policy from tm_text_unit_current_variant_aud", String.class))
          .isNull();
      jdbc.update(
          "update tm_text_unit_current_variant set update_policy = 'PRESERVE', tm_text_unit_variant_id = null where id = 1");
      assertThat(
              jdbc.queryForObject(
                  "select update_policy from tm_text_unit_current_variant where id = 1",
                  String.class))
          .isEqualTo("PRESERVE");
      jdbc.update("insert into tm_text_unit_current_variant (id) values (3)");
      assertThat(
              jdbc.queryForObject(
                  "select update_policy from tm_text_unit_current_variant where id = 3",
                  String.class))
          .isEqualTo("NORMAL");
    } finally {
      jdbc.execute("shutdown");
    }
  }
}
