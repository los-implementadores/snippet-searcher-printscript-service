package org.snippetsearcher.printscript.core.language;

import java.util.Objects;

/**
 * A lint or formatting rule the engine knows, described without the library's types.
 *
 * <p>A rule is turned on by putting its {@code id} in the rules map. A rule with a value keeps it
 * under {@code valueKey}: the id itself (for example {@code indentSize: 4}) or a parameter of the
 * rule (for example {@code activeNamingConvention: true} with {@code namingConventionFormat:
 * "camelCase"}).
 *
 * @param id the key that turns the rule on
 * @param valueType the type of the rule's value, {@link ValueType#NONE} if it only turns on or off
 * @param valueKey where the value goes in the rules map; {@code null} if the rule has no value
 */
public record RuleSpec(String id, ValueType valueType, String valueKey) {

  /** The type of a rule's value. */
  public enum ValueType {
    /** The rule has no value: it is on or off. */
    NONE,
    BOOLEAN,
    INTEGER,
    TEXT
  }

  public RuleSpec {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(valueType, "valueType");
    if ((valueType == ValueType.NONE) != (valueKey == null)) {
      throw new IllegalArgumentException("Only a rule with a value has a valueKey: " + id);
    }
  }

  /** A rule without a value: it is on or off. */
  public static RuleSpec flag(String id) {
    return new RuleSpec(id, ValueType.NONE, null);
  }

  public boolean hasValue() {
    return valueType != ValueType.NONE;
  }
}
