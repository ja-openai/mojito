package com.box.l10n.mojito.entity;

import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckerType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.List;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.envers.Audited;
import org.hibernate.type.SqlTypes;

@Entity
@Audited
@Table(name = "integrity_checker_configuration")
public class IntegrityCheckerConfiguration {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(nullable = false, unique = true, length = 120)
  private String name;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "rules_json", nullable = false)
  private List<Rule> rules = List.of();

  public record Rule(String assetExtension, IntegrityCheckerType integrityCheckerType) {}

  public Long getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public void setName(String name) {
    this.name = name;
  }

  public List<Rule> getRules() {
    return rules;
  }

  public void setRules(List<Rule> rules) {
    this.rules = List.copyOf(rules);
  }
}
