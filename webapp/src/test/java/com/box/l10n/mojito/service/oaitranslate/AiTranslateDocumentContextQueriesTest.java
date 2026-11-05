package com.box.l10n.mojito.service.oaitranslate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextQueries.Row;
import jakarta.persistence.EntityManager;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

/**
 * Exercises the document-context queries with local in-memory tables and wholly synthetic content.
 */
public class AiTranslateDocumentContextQueriesTest {
  @Test
  public void resolvesCurrentBranchAndLocaleAndBoundsAlignedTextBeforeLoadingRows() {
    var source =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:translation-document-" + UUID.randomUUID() + ";sql.syntax_mys=true",
            "sa",
            "");
    var jdbc = new JdbcTemplate(source);
    jdbc.execute("create table repository (id bigint primary key)");
    jdbc.execute("create table locale (id bigint primary key)");
    jdbc.execute(
        "create table repository_locale (id bigint primary key, repository_id bigint, locale_id bigint)");
    jdbc.execute(
        "create table asset (id bigint primary key, path varchar(255), repository_id bigint, deleted bit, last_successful_asset_extraction_id bigint)");
    jdbc.execute("create table branch (id bigint primary key, repository_id bigint, deleted bit)");
    jdbc.execute(
        "create table asset_extraction (id bigint primary key, asset_id bigint, content_md5 varchar(32), filter_options_md5 varchar(32))");
    jdbc.execute(
        "create table asset_extraction_by_branch (id bigint primary key, asset_id bigint, branch_id bigint, asset_extraction_id bigint, deleted bit)");
    jdbc.execute(
        "create table asset_text_unit (id bigint primary key, asset_extraction_id bigint, name varchar(255), content varchar(4000), comment varchar(4000), context_position integer)");
    jdbc.execute(
        "create table asset_text_unit_usages (asset_text_unit_id bigint, usages varchar(4000))");
    jdbc.execute(
        "create table tm_text_unit (id bigint primary key, asset_id bigint, content varchar(4000))");
    jdbc.execute(
        "create table asset_text_unit_to_tm_text_unit (id bigint primary key, asset_extraction_id bigint, asset_text_unit_id bigint, tm_text_unit_id bigint)");
    jdbc.execute(
        "create table tm_text_unit_current_variant (id bigint primary key, tm_text_unit_id bigint, locale_id bigint, tm_text_unit_variant_id bigint)");
    jdbc.execute(
        "create table tm_text_unit_variant (id bigint primary key, tm_text_unit_id bigint, locale_id bigint, content clob, status varchar(255), included_in_localized_file bit)");
    jdbc.execute(
        "create table tm_text_unit_variant_leveraging (id bigint primary key, tm_text_unit_variant_id bigint, source_tm_text_unit_id bigint)");
    jdbc.update("insert into repository values (10), (20)");
    jdbc.update("insert into locale values (11), (12), (13)");
    jdbc.update("insert into repository_locale values (1,10,11), (2,10,12), (3,20,11)");
    jdbc.update(
        "insert into asset values (2,'guide.mdx',10,false,20), (3,'other.mdx',20,false,30), (4,'virtual-catalog',10,false,40)");
    jdbc.update("insert into branch values (1,10,false), (2,10,false), (3,20,false)");
    jdbc.update(
        "insert into asset_extraction values (20,2,'main','filter'), (21,2,'feature','filter'), (30,3,'other','filter'), (40,4,null,null)");
    jdbc.update(
        "insert into asset_extraction_by_branch values (1,2,1,20,false), (2,2,2,21,false), (3,3,3,30,false)");
    jdbc.update(
        "insert into tm_text_unit values (20,2,'Main source'), (21,2,'Feature source'), (22,2,'New source'), (99,2,'Previous source'), (40,4,'Virtual title'), (41,4,'Virtual body')");
    jdbc.update(
        "insert into asset_text_unit values (20,20,'title','Main source','Heading',null), (21,21,'title','Feature source',null,null), (22,20,'new','New source',null,null), (40,40,'title','Virtual title',null,2), (41,40,'body','Virtual body',null,1)");
    jdbc.update(
        "insert into asset_text_unit_to_tm_text_unit values (20,20,20,20), (21,21,21,21), (22,20,22,22), (40,40,40,40), (41,40,41,41)");
    jdbc.update(
        "insert into tm_text_unit_variant values (200,20,11,'Principal','APPROVED',true), (201,21,11,'Fonctionnalité','REVIEW_NEEDED',true), (202,20,12,'Hauptseite','APPROVED',false)");
    jdbc.update(
        "insert into tm_text_unit_current_variant values (200,20,11,200), (201,21,11,201), (202,20,12,202)");
    jdbc.update("insert into tm_text_unit_variant_leveraging values (1,200,99)");
    jdbc.update(
        "insert into asset_text_unit_usages values (20,'page.tsx:10:4'), (20,'dialog.tsx:5:2'), (21,'feature.tsx:3:1'), (22,'page.tsx:11:4')");

    var factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(source);
    factory.setPackagesToScan("com.box.l10n.mojito.entity");
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "none"));
    factory.afterPropertiesSet();
    try (EntityManager entityManager = factory.getObject().createEntityManager()) {
      var queries = new AiTranslateDocumentContextQueries(entityManager);
      var main = queries.load(10L, 2L, 1L, 11L).orElseThrow();
      assertThat(main.metadata().assetExtractionId()).isEqualTo(20L);
      assertThat(main.metadata().sourceRevision()).isEqualTo("main");
      assertThat(main.rows()).extracting(Row::tmTextUnitId).containsExactlyInAnyOrder(20L, 22L);
      var title =
          main.rows().stream().filter(row -> row.tmTextUnitId() == 20).findFirst().orElseThrow();
      assertThat(title.target()).isEqualTo("Principal");
      assertThat(title.previousSource()).isEqualTo("Previous source");
      assertThat(title.sourceDescription()).isEqualTo("Heading");
      assertThat(main.usagesByTextUnitId()).containsOnlyKeys(20L, 22L);
      assertThat(main.usagesByTextUnitId().get(20L))
          .containsExactly("dialog.tsx:5:2", "page.tsx:10:4");
      assertThat(main.usagesByTextUnitId().get(22L)).containsExactly("page.tsx:11:4");
      // Locations are current extraction metadata and may move without changing translation IDs.
      jdbc.update(
          "update asset_text_unit_usages set usages='page.tsx:2:1' where asset_text_unit_id=22");
      assertThat(queries.load(10L, 2L, 1L, 11L).orElseThrow().usagesByTextUnitId().get(22L))
          .containsExactly("page.tsx:2:1");

      // Any extracted format is eligible. A raw template and content hash are optional.
      jdbc.update("update asset set path='messages.json' where id=2");
      jdbc.update(
          "update asset_extraction set content_md5=null, filter_options_md5=null where id=20");
      var generic = queries.load(10L, 2L, 1L, 11L).orElseThrow();
      assertThat(generic.metadata().assetPath()).isEqualTo("messages.json");
      assertThat(generic.metadata().sourceRevision()).isNull();
      assertThat(generic.rows()).extracting(Row::tmTextUnitId).containsExactly(20L, 22L);
      jdbc.update(
          "update asset_extraction set content_md5='main', filter_options_md5='filter' where id=20");

      // Virtual assets have a current extraction but no branch mapping or raw asset hash.
      var virtual = queries.load(10L, 4L, null, 11L).orElseThrow();
      assertThat(virtual.metadata().branchId()).isNull();
      assertThat(virtual.metadata().sourceRevision()).isNull();
      assertThat(virtual.rows())
          .extracting(Row::source)
          .containsExactly("Virtual title", "Virtual body");
      assertThat(virtual.rows()).extracting(Row::contextPosition).containsExactly(2, 1);
      assertThat(virtual.usagesByTextUnitId()).isEmpty();
      assertThat(queries.load(20L, 4L, null, 11L)).isEmpty();
      assertThat(queries.load(10L, 4L, null, 13L)).isEmpty();
      assertThat(queries.load(10L, 4L, 1L, 11L)).isEmpty();
      jdbc.update("update asset set deleted=true where id=4");
      assertThat(queries.load(10L, 4L, null, 11L)).isEmpty();
      jdbc.update("update asset set deleted=false where id=4");
      assertThat(queries.load(10L, 2L, 2L, 11L).orElseThrow().rows())
          .extracting(Row::target)
          .containsExactly("Fonctionnalité");
      var german = queries.load(10L, 2L, 1L, 12L).orElseThrow().rows();
      assertThat(german).extracting(Row::target).containsExactlyInAnyOrder("Hauptseite", null);
      assertThat(
              german.stream()
                  .filter(row -> row.target() != null)
                  .findFirst()
                  .orElseThrow()
                  .includedInLocalizedFile())
          .isFalse();

      // Merged usages cannot provide branch-local positions or consume its context budget.
      for (int i = 0; i < 550; i++) {
        jdbc.update(
            "insert into asset_text_unit_usages values (20, ?)",
            "a".repeat(475) + "/view" + i + ".tsx:2:3");
      }
      var merged = queries.load(10L, 2L, null, 11L).orElseThrow();
      assertThat(merged.usagesByTextUnitId()).isEmpty();
      assertThat(merged.rows()).hasSize(2);
      assertThat(queries.load(10L, 2L, 1L, 11L)).isEmpty();
      jdbc.update("delete from asset_text_unit_usages where usages like 'aaa%'");

      // A current-variant pointer into another locale must leave its source row untranslated.
      jdbc.update(
          "update tm_text_unit_current_variant set tm_text_unit_variant_id=200 where id=202");
      assertThat(queries.load(10L, 2L, 1L, 12L).orElseThrow().rows())
          .extracting(Row::tmTextUnitId, Row::target, Row::previousSource)
          .containsExactly(tuple(20L, null, null), tuple(22L, null, null));

      assertThat(queries.load(20L, 2L, 1L, 11L)).isEmpty();
      assertThat(queries.load(10L, 2L, 3L, 11L)).isEmpty();
      assertThat(queries.load(10L, 2L, 1L, 13L)).isEmpty();

      jdbc.update("update tm_text_unit_variant set content=? where id=200", "x".repeat(256_001));
      assertThat(queries.load(10L, 2L, 1L, 11L)).isEmpty();
      assertThat(queries.load(10L, 2L, 2L, 11L)).isPresent();
      jdbc.update("update tm_text_unit_variant set content='Principal' where id=200");

      // Updated branch pointers select only the new extraction, never retained union members.
      jdbc.update("update asset_extraction_by_branch set asset_extraction_id=21 where id=1");
      assertThat(queries.load(10L, 2L, 1L, 11L).orElseThrow().rows())
          .extracting(Row::source)
          .containsExactly("Feature source");
      // A broken cross-repository extraction mapping fails closed.
      jdbc.update("update asset_extraction_by_branch set asset_extraction_id=30 where id=1");
      assertThat(queries.load(10L, 2L, 1L, 11L)).isEmpty();
    } finally {
      factory.destroy();
      jdbc.execute("shutdown");
    }
  }
}
