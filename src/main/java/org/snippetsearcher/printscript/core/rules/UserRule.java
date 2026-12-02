package org.snippetsearcher.printscript.core.rules;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A rule one user saved. See {@code V1__create_user_rule.sql}. */
@Entity
@Table(name = "user_rule")
public class UserRule {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "user_id", nullable = false)
  private String userId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private RuleKind kind;

  @Column(name = "rule_id", nullable = false, length = 128)
  private String ruleId;

  @Column(nullable = false)
  private boolean active;

  @Column(name = "rule_value")
  private String value;

  protected UserRule() {}

  public UserRule(String userId, RuleKind kind, String ruleId, boolean active, String value) {
    this.userId = userId;
    this.kind = kind;
    this.ruleId = ruleId;
    this.active = active;
    this.value = value;
  }

  public String getRuleId() {
    return ruleId;
  }

  public boolean isActive() {
    return active;
  }

  /** The value as text, or {@code null} if the rule has none. */
  public String getValue() {
    return value;
  }
}
