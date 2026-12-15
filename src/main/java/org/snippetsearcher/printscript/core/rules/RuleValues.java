package org.snippetsearcher.printscript.core.rules;

import java.math.BigInteger;
import java.util.Map;
import org.snippetsearcher.printscript.core.language.InvalidRulesException;
import org.snippetsearcher.printscript.core.language.RuleSpec;

/**
 * The value of a rule, on its way in and out of the database: checks the one a user sends has the
 * type of the rule, and reads back the one that was saved as text.
 *
 * <p>Only the type is checked here. Whether the engine takes that value (a naming convention it
 * knows, say) is asked to the engine with the whole config, in {@link RulesService}.
 */
final class RuleValues {

  private RuleValues() {}

  /**
   * The value to save: the one sent if it has the right type, or the default if none was sent. A
   * rule without a value ignores whatever is sent.
   */
  static Object checkedValue(Rule rule, RuleSpec spec, Map<String, Object> defaults) {
    if (!spec.hasValue()) {
      return null;
    }
    if (rule.value() == null) {
      Object defaultValue = defaults.get(spec.valueKey());
      if (defaultValue == null && rule.isActive()) {
        throw new InvalidRulesException("Rule " + rule.id() + " needs a value");
      }
      return defaultValue;
    }
    return switch (spec.valueType()) {
      case INTEGER -> checkedInteger(rule);
      case BOOLEAN -> checkedBoolean(rule);
      case TEXT -> checkedText(rule);
      case NONE -> null;
    };
  }

  private static Boolean checkedBoolean(Rule rule) {
    if (rule.value() instanceof Boolean flag) {
      return flag;
    }
    throw new InvalidRulesException("Rule " + rule.id() + " needs true or false");
  }

  private static String checkedText(Rule rule) {
    if (rule.value() instanceof String text && !text.isBlank()) {
      return text;
    }
    throw new InvalidRulesException("Rule " + rule.id() + " needs a text");
  }

  private static Integer checkedInteger(Rule rule) {
    Object value = rule.value();
    boolean integral =
        value instanceof Integer
            || value instanceof Long
            || value instanceof Short
            || value instanceof BigInteger;
    if (integral) {
      BigInteger number = new BigInteger(value.toString());
      if (number.signum() >= 0 && number.bitLength() < Integer.SIZE) {
        return number.intValue();
      }
    }
    throw new InvalidRulesException("Rule " + rule.id() + " needs a non-negative whole number");
  }

  /** Reads back a saved value; {@code null} if it no longer fits the rule's type. */
  static Object parse(RuleSpec spec, String saved) {
    if (saved == null) {
      return null;
    }
    return switch (spec.valueType()) {
      case INTEGER -> {
        try {
          yield Integer.valueOf(saved);
        } catch (NumberFormatException e) {
          yield null;
        }
      }
      case BOOLEAN -> "true".equals(saved) || "false".equals(saved) ? Boolean.valueOf(saved) : null;
      case TEXT -> saved;
      case NONE -> null;
    };
  }
}
