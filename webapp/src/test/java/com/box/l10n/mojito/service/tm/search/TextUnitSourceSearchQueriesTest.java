package com.box.l10n.mojito.service.tm.search;

import static org.assertj.core.api.Assertions.assertThat;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.textunit.TextUnitSearchBody;
import com.box.l10n.mojito.rest.textunit.TextUnitSearchRequestMapper;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.LongStream;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

/**
 * Runs the production row and distinct-source predicates in HSQL, without an application server.
 */
public class TextUnitSourceSearchQueriesTest {
  private static JdbcTemplate jdbc;
  private static LocalContainerEntityManagerFactoryBean factory;
  private static JpaTransactionManager transactions;
  private TextUnitSearcher searcher;
  private ThreadBoundTransactionAdvice advice;

  @BeforeClass
  public static void database() {
    var source =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:source-search-" + UUID.randomUUID() + ";sql.syntax_mys=true",
            "sa",
            "");
    jdbc = new JdbcTemplate(source);
    jdbc.execute("create table locale (id bigint primary key, bcp47_tag varchar(35))");
    jdbc.execute("create table repository (id bigint primary key, name varchar(255))");
    jdbc.execute(
        "create table repository_locale (id bigint primary key, repository_id bigint, locale_id bigint, parent_locale bigint)");
    jdbc.execute(
        "create table asset (id bigint primary key, repository_id bigint, path varchar(255), deleted boolean, last_successful_asset_extraction_id bigint)");
    jdbc.execute(
        "create table tm_text_unit (id bigint primary key, asset_id bigint, tm_id bigint, plural_form_id bigint, name varchar(255), content varchar(255), content_md5 varchar(32), comment varchar(255), plural_form_other varchar(255), created_date timestamp with time zone)");
    jdbc.execute(
        "create table tm_text_unit_current_variant (id bigint primary key, tm_text_unit_id bigint, locale_id bigint, tm_text_unit_variant_id bigint)");
    jdbc.execute(
        "create table tm_text_unit_variant (id bigint primary key, content varchar(255), content_md5 varchar(32), status varchar(32), included_in_localized_file boolean, comment varchar(255), created_date timestamp with time zone, created_by_user_id bigint)");
    jdbc.execute(
        "create table asset_text_unit_to_tm_text_unit (id bigint primary key, tm_text_unit_id bigint, asset_text_unit_id bigint, asset_extraction_id bigint)");
    jdbc.execute(
        "create table asset_text_unit (id bigint primary key, branch_id bigint, do_not_translate boolean, asset_extraction_id bigint)");
    jdbc.execute(
        "create table asset_text_unit_usages (asset_text_unit_id bigint, usages varchar(255))");
    jdbc.execute("create table plural_form (id bigint primary key, name varchar(35))");
    jdbc.execute(
        "create table plural_form_for_locale (id bigint primary key, locale_id bigint, plural_form_id bigint)");
    jdbc.execute("create table user (id bigint primary key, username varchar(255))");
    jdbc.update("insert into locale values (1,'en'),(2,'fr'),(3,'de')");
    jdbc.update("insert into repository values (10,'example-project'),(20,'other-project')");
    jdbc.update(
        "insert into repository_locale values (1,10,1,null),(2,10,2,1),(3,10,3,1),(4,20,1,null),(5,20,2,4)");
    jdbc.update("insert into plural_form values (1,'one'),(2,'many')");
    jdbc.update("insert into plural_form_for_locale values (1,2,1),(2,3,1),(3,3,2)");
    factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(source);
    factory.setPackagesToScan("com.box.l10n.mojito.entity");
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "none"));
    factory.afterPropertiesSet();
    transactions = new JpaTransactionManager(factory.getObject());
    transactions.afterPropertiesSet();
  }

  @AfterClass
  public static void closeDatabase() {
    if (factory != null) factory.destroy();
    if (jdbc != null) jdbc.execute("shutdown");
  }

  @Before
  public void setup() {
    for (String table :
        List.of(
            "asset_text_unit_usages",
            "asset_text_unit_to_tm_text_unit",
            "asset_text_unit",
            "tm_text_unit_current_variant",
            "tm_text_unit_variant",
            "tm_text_unit",
            "asset")) {
      jdbc.update("delete from " + table);
    }
    jdbc.update(
        "insert into asset values (1,10,'messages.json',false,1),(2,20,'other.json',false,2),(3,10,'deleted.json',true,3)");
    advice = new ThreadBoundTransactionAdvice(transactions);
    searcher =
        new TextUnitSearcher(
            SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()));
  }

  @After
  public void closeAdvice() {
    advice.close();
  }

  @Test
  public void
      distinctKeysetTraversesAllPagesDespiteDuplicateLocalesAndMappingsAndEarlierDeletion() {
    LongStream.rangeClosed(1, 205).forEach(id -> source(id, 1, null));
    // Two current extraction rows and three configured locales multiply the normal row search.
    mapping(1, 1, 7, false);
    mapping(2, 1, 7, false);
    var filter = filter("{}");
    assertThat(searcher.search(filter)).hasSize(618);
    Long maximum = searcher.maxMatchingSourceId(filter);
    assertThat(maximum).isEqualTo(205L);
    var all = new ArrayList<Long>(searcher.searchSourceIds(filter, 0, maximum, 100));
    assertThat(all).containsExactlyElementsOf(LongStream.rangeClosed(1, 100).boxed().toList());
    // Offset paging would now skip a source. Source IDs are immutable and remain valid cursors.
    jdbc.update("delete from tm_text_unit where id=1");
    source(206, 1, null);
    all.addAll(searcher.searchSourceIds(filter, 100, maximum, 100));
    all.addAll(searcher.searchSourceIds(filter, 200, maximum, 100));
    assertThat(all).containsExactlyElementsOf(LongStream.rangeClosed(1, 205).boxed().toList());
    assertThat(searcher.searchSourceIds(filter, 205, maximum, 100)).isEmpty();
  }

  @Test
  public void compoundSearchLocaleStatusBranchUsageAndDatesMatchWorkbenchRowsExactly() {
    for (long id = 1; id <= 7; id++) {
      source(id, id == 5 ? 2 : id == 6 ? 3 : 1, null);
      mapping(id, id, id == 2 ? 8 : 7, id == 3);
      translation(
          id, 2, id == 4 ? "REVIEW_NEEDED" : "APPROVED", id == 7 ? "2025-01-01" : "2026-01-01");
      jdbc.update(
          "insert into asset_text_unit_usages values (?, 'screen:10'), (?, 'screen:11')", id, id);
    }
    var filter =
        filter(
            """
        {"repositoryNames":["example-project"],"localeTags":["fr"],"usedFilter":"USED",
        "statusFilter":"APPROVED_AND_NOT_REJECTED","branchId":7,"doNotTranslateFilter":false,
        "tmTextUnitVariantCreatedAfter":"2025-06-01T00:00:00Z",
        "textSearch":{"operator":"AND","predicates":[
          {"field":"source","searchType":"CONTAINS","value":"ready"},
          {"field":"location","searchType":"ILIKE","value":"screen:%"}]}}
        """);
    assertMatchesRows(filter, 1L);
    assertThat(searcher.maxMatchingSourceId(filter)).isEqualTo(1L);
  }

  @Test
  public void targetSearchSelectsDistinctSourcesUsingTheSameLocalePredicatesAsWorkbench() {
    for (long id = 1; id <= 4; id++) source(id, id == 4 ? 2 : 1, null);
    translation(1, 2, "APPROVED", "2026-01-01");
    translation(1, 3, "APPROVED", "2026-01-01");
    translation(2, 2, "APPROVED", "2026-01-01");
    translation(2, 3, "APPROVED", "2026-01-01");
    translation(3, 2, "APPROVED", "2026-01-01");
    translation(4, 2, "APPROVED", "2026-01-01");
    jdbc.update(
        "update tm_text_unit_variant set content='Attendre',content_md5=? where id in (22,32)",
        DigestUtils.md5Hex("Attendre"));
    mapping(1, 1, 7, false);
    mapping(2, 1, 7, false);
    assertMatchesRows(
        filter("{\"localeTags\":[\"fr\"],\"target\":\"Prêt\",\"searchType\":\"EXACT\"}"), 1L);
    var compound =
        filter(
            """
        {"localeTags":["fr","de"],"textSearch":{"operator":"AND","predicates":[
        {"field":"target","searchType":"CONTAINS","value":"Prêt"}]}}
        """);
    assertMatchesRows(compound, 1L, 2L);
    assertThat(searcher.maxMatchingSourceId(compound)).isEqualTo(2L);
    assertThat(jdbc.queryForList("select distinct content from tm_text_unit", String.class))
        .containsExactly("It's ready");
  }

  @Test
  public void pluralAndMissingTranslationFiltersRetainLocaleSpecificMembership() {
    source(1, 1, null);
    source(2, 1, 1L);
    source(3, 1, 2L);
    translation(1, 2, "APPROVED", "2026-01-01");
    translation(2, 2, "APPROVED", "2026-01-01");
    assertMatchesRows(filter("{\"localeTags\":[\"fr\"]}"), 1L, 2L);
    assertMatchesRows(filter("{\"localeTags\":[\"de\"]}"), 1L, 2L, 3L);
    assertMatchesRows(filter("{\"localeTags\":[\"fr\"],\"statusFilter\":\"UNTRANSLATED\"}"));
    assertMatchesRows(
        filter(
            "{\"localeTags\":[\"fr\"],\"pluralFormFiltered\":false,\"statusFilter\":\"UNTRANSLATED\"}"),
        3L);
    assertMatchesRows(filter("{\"localeTags\":[\"de\"],\"pluralFormExcluded\":true}"), 1L);
    assertMatchesRows(filter("{\"localeTags\":[\"en\"]}"), 1L);
  }

  @Test
  public void sourceOnlySearchPagesDistinctSourcesWithoutTranslationsOrLocalePluralFiltering() {
    source(1, 1, null);
    source(2, 1, 1L);
    source(3, 1, 2L);
    mapping(1, 1, 7, false);
    mapping(2, 1, 8, false);
    var parameters =
        filter(
            """
        {"sourceOnly":true,"localeTags":["fr"],"statusFilter":"TRANSLATED",
        "tmTextUnitVariantCreatedAfter":"2030-01-01T00:00:00Z"}
        """);
    parameters.setLimit(2);
    var first = searcher.search(parameters);
    assertThat(first).extracting(TextUnitDTO::getTmTextUnitId).containsExactly(1L, 2L);
    assertThat(first).extracting(TextUnitDTO::getTargetLocale).containsOnly("en");
    parameters.setOffset(2);
    assertThat(searcher.search(parameters))
        .extracting(TextUnitDTO::getTmTextUnitId)
        .containsExactly(3L);
    // A different repository may have a different source locale and no target locales.
    jdbc.update("insert into repository values (30,'source-project')");
    jdbc.update("insert into repository_locale values (6,30,3,null)");
    jdbc.update("insert into asset values (4,30,'source.json',false,4)");
    try {
      source(4, 4, null);
      var all = filter("{\"sourceOnly\":true,\"repositoryIds\":[10,30]}");
      assertThat(searcher.search(all))
          .extracting(TextUnitDTO::getTmTextUnitId)
          .containsExactly(1L, 2L, 3L, 4L);
      assertThat(searcher.search(all).getLast().getTargetLocale()).isEqualTo("de");
    } finally {
      jdbc.update("delete from repository_locale where id=6");
      jdbc.update("delete from repository where id=30");
    }
  }

  private TextUnitSearcherParameters filter(String json) {
    ObjectMapper mapper = new ObjectMapper();
    var body = mapper.convertValue(mapper.readTreeUnchecked(json), TextUnitSearchBody.class);
    if (body.getRepositoryIds() == null && body.getRepositoryNames() == null)
      body.setRepositoryIds(new ArrayList<>(List.of(10L)));
    body.setLimit(null);
    body.setOffset(null);
    var parameters = TextUnitSearchRequestMapper.toParameters(body);
    parameters.setRootLocaleExcluded(false);
    return parameters;
  }

  private void assertMatchesRows(TextUnitSearcherParameters filter, Long... expected) {
    assertThat(
            searcher.search(filter).stream()
                .map(TextUnitDTO::getTmTextUnitId)
                .distinct()
                .sorted()
                .toList())
        .containsExactly(expected);
    assertThat(searcher.searchSourceIds(filter, 0, 1000, 100)).containsExactly(expected);
  }

  private void source(long id, long assetId, Long pluralFormId) {
    jdbc.update(
        "insert into tm_text_unit (id,asset_id,tm_id,plural_form_id,name,content,content_md5,comment,created_date) values (?,?,1,?,?,?,?,'Button label',timestamp '2026-01-01 00:00:00')",
        id,
        assetId,
        pluralFormId,
        "key." + id,
        "It's ready",
        DigestUtils.md5Hex("It's ready"));
  }

  private void mapping(long id, long sourceId, long branchId, boolean doNotTranslate) {
    Long assetId =
        jdbc.queryForObject("select asset_id from tm_text_unit where id=?", Long.class, sourceId);
    jdbc.update(
        "insert into asset_text_unit values (?,?,?,?)", id, branchId, doNotTranslate, assetId);
    jdbc.update(
        "insert into asset_text_unit_to_tm_text_unit values (?,?,?,?)", id, sourceId, id, assetId);
  }

  private void translation(long sourceId, long localeId, String status, String date) {
    long id = sourceId * 10 + localeId;
    jdbc.update(
        "insert into tm_text_unit_variant (id,content,content_md5,status,included_in_localized_file,created_date) values (?,'Prêt',?,?,true,cast(? as timestamp with time zone))",
        id,
        DigestUtils.md5Hex("Prêt"),
        status,
        date + " 00:00:00+00:00");
    jdbc.update(
        "insert into tm_text_unit_current_variant values (?,?,?,?)", id, sourceId, localeId, id);
  }
}
