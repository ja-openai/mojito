package com.box.l10n.mojito.service.integrityconfig;

import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService.Rule;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class IntegrityCheckerConfigurationStore {
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;

  public IntegrityCheckerConfigurationStore(JdbcTemplate jdbc, ObjectMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  public record StoredConfiguration(Long id, String name, List<Rule> rules) {}

  public List<StoredConfiguration> list() {
    return jdbc.query(
        "select id, name, rules_json from integrity_checker_configuration order by name, id",
        (row, index) ->
            new StoredConfiguration(
                row.getLong("id"), row.getString("name"), readRules(row.getString("rules_json"))));
  }

  public Optional<StoredConfiguration> find(Long id) {
    return jdbc
        .query(
            "select id, name, rules_json from integrity_checker_configuration where id = ?",
            (row, index) ->
                new StoredConfiguration(
                    row.getLong("id"),
                    row.getString("name"),
                    readRules(row.getString("rules_json"))),
            id)
        .stream()
        .findFirst();
  }

  public Long create(String name, List<Rule> rules) {
    var key = new GeneratedKeyHolder();
    jdbc.update(
        connection -> {
          var statement =
              connection.prepareStatement(
                  "insert into integrity_checker_configuration(name, rules_json) values (?, ?)",
                  Statement.RETURN_GENERATED_KEYS);
          statement.setString(1, name);
          statement.setString(2, writeRules(rules));
          return statement;
        },
        key);
    return key.getKey().longValue();
  }

  public void update(Long id, String name, List<Rule> rules) {
    if (jdbc.update(
            "update integrity_checker_configuration set name = ?, rules_json = ? where id = ?",
            name,
            writeRules(rules),
            id)
        != 1) throw new IllegalArgumentException("Integrity checker configuration does not exist");
  }

  public Long assignment(Long repositoryId) {
    return jdbc
        .query(
            "select configuration_id from repository_integrity_configuration where repository_id = ?",
            (row, index) -> row.getLong(1),
            repositoryId)
        .stream()
        .findFirst()
        .orElse(null);
  }

  public void assign(Long repositoryId, Long configurationId) {
    jdbc.update(
        "delete from repository_integrity_configuration where repository_id = ?", repositoryId);
    if (configurationId != null)
      jdbc.update(
          "insert into repository_integrity_configuration(repository_id, configuration_id) values (?, ?)",
          repositoryId,
          configurationId);
  }

  public List<Long> repositoryIds(Long configurationId) {
    return jdbc.query(
        "select a.repository_id from repository_integrity_configuration a join repository r on r.id = a.repository_id where a.configuration_id = ? and (r.deleted = false or r.deleted is null) order by a.repository_id",
        (row, index) -> row.getLong(1),
        configurationId);
  }

  public Map<Long, List<Rule>> assignedRules(List<Long> repositoryIds) {
    if (repositoryIds.isEmpty()) return Map.of();
    String placeholders = repositoryIds.stream().map(id -> "?").collect(Collectors.joining(","));
    return jdbc
        .query(
            "select a.repository_id, c.rules_json from repository_integrity_configuration a join integrity_checker_configuration c on c.id = a.configuration_id where a.repository_id in ("
                + placeholders
                + ")",
            (row, index) -> Map.entry(row.getLong(1), readRules(row.getString(2))),
            repositoryIds.toArray())
        .stream()
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  private List<Rule> readRules(String value) {
    try {
      return json.readValue(value, new TypeReference<List<Rule>>() {});
    } catch (Exception exception) {
      throw new IllegalStateException("Could not read integrity checker configuration", exception);
    }
  }

  private String writeRules(List<Rule> rules) {
    try {
      return json.writeValueAsString(rules);
    } catch (Exception exception) {
      throw new IllegalArgumentException(
          "Could not encode integrity checker configuration", exception);
    }
  }
}
