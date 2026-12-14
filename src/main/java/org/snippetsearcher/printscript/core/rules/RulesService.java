package org.snippetsearcher.printscript.core.rules;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.snippetsearcher.printscript.core.language.InvalidRulesException;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.language.RuleSpec;
import org.snippetsearcher.printscript.messaging.EventProperties;
import org.snippetsearcher.printscript.messaging.EventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The lint and formatting rules of each user. The engine says which rules exist and their defaults;
 * this service keeps what each user changed.
 *
 * <p>A rule the user never saved takes the engine's default, so a user who saved nothing gets
 * exactly the engine's defaults. A {@code PUT} replaces what the user saved for that kind: rules
 * left out go back to their default.
 *
 * <p>When a {@code PUT} changes what the engine gets ({@link #lintConfig}, {@link #formatConfig}),
 * it publishes {@link RulesChanged} through the outbox, in the same transaction, so snippets asks
 * for every snippet of the user to be linted or formatted again.
 */
@Service
public class RulesService {

  private final LanguageEngine engine;
  private final UserRuleRepository repository;
  private final EventPublisher events;
  private final String language;

  public RulesService(
      LanguageEngine engine,
      UserRuleRepository repository,
      EventPublisher events,
      EventProperties eventProperties) {
    this.engine = engine;
    this.repository = repository;
    this.events = events;
    this.language = eventProperties.language();
  }

  /** Every rule of that kind, with the user's state or the default. */
  @Transactional(readOnly = true)
  public List<Rule> rules(String userId, RuleKind kind) {
    Map<String, UserRule> saved =
        repository.findByUserIdAndKind(userId, kind).stream()
            .collect(Collectors.toMap(UserRule::getRuleId, Function.identity()));
    Map<String, Object> defaults = defaults(kind);
    return specs(kind).stream().map(spec -> toRule(spec, saved.get(spec.id()), defaults)).toList();
  }

  /**
   * Replaces the rules the user saved for that kind. If that changes the config the engine gets,
   * publishes {@code lint-rules-changed} or {@code format-rules-changed}; saving the same effective
   * rules again (or changing the value of an inactive rule) publishes nothing.
   *
   * @return every rule of that kind, as {@link #rules} returns them
   * @throws InvalidRulesException if a rule is unknown, repeated or has a value of the wrong type
   */
  @Transactional
  public List<Rule> replace(String userId, RuleKind kind, List<Rule> rules) {
    if (rules == null) {
      throw new InvalidRulesException("Expected a list of rules");
    }
    Map<String, RuleSpec> specs =
        specs(kind).stream().collect(Collectors.toMap(RuleSpec::id, Function.identity()));
    Map<String, Object> defaults = defaults(kind);
    Set<String> seen = new HashSet<>();
    List<UserRule> toSave = new ArrayList<>();
    for (Rule rule : rules) {
      RuleSpec spec = specFor(rule, kind, specs, seen);
      Object value = checkedValue(rule, spec, defaults);
      toSave.add(
          new UserRule(
              userId,
              kind,
              spec.id(),
              rule.isActive(),
              value == null ? null : String.valueOf(value)));
    }
    Map<String, Object> before = toConfig(kind, rules(userId, kind));
    repository.deleteByUserIdAndKind(userId, kind);
    repository.saveAll(toSave);
    List<Rule> after = rules(userId, kind);
    if (!before.equals(toConfig(kind, after))) {
      events.publish(RulesChanged.typeOf(kind), new RulesChanged(userId, language));
    }
    return after;
  }

  /** The user's lint rules as the map {@link LanguageEngine#lint} takes. */
  @Transactional(readOnly = true)
  public Map<String, Object> lintConfig(String userId) {
    return toConfig(RuleKind.LINT, rules(userId, RuleKind.LINT));
  }

  /** The user's formatting rules as the map {@link LanguageEngine#format} takes. */
  @Transactional(readOnly = true)
  public Map<String, Object> formatConfig(String userId) {
    return toConfig(RuleKind.FORMAT, rules(userId, RuleKind.FORMAT));
  }

  /**
   * An inactive rule is left out (the engine only applies the rules it finds). An active one puts
   * its id, and its value where the engine reads it.
   */
  private Map<String, Object> toConfig(RuleKind kind, List<Rule> rules) {
    Map<String, RuleSpec> specs =
        specs(kind).stream().collect(Collectors.toMap(RuleSpec::id, Function.identity()));
    Map<String, Object> config = new LinkedHashMap<>();
    for (Rule rule : rules) {
      if (!rule.isActive()) {
        continue;
      }
      RuleSpec spec = specs.get(rule.id());
      if (!rule.id().equals(spec.valueKey())) {
        config.put(rule.id(), true);
      }
      if (spec.hasValue() && rule.value() != null) {
        config.put(spec.valueKey(), rule.value());
      }
    }
    return Collections.unmodifiableMap(config);
  }

  private Rule toRule(RuleSpec spec, UserRule saved, Map<String, Object> defaults) {
    Object initial = initialValue(spec, defaults);
    if (saved == null) {
      return new Rule(spec.id(), spec.id(), isOnByDefault(spec, defaults), initial);
    }
    Object value = spec.hasValue() ? parse(spec, saved.getValue()) : null;
    return new Rule(spec.id(), spec.id(), saved.isActive(), value == null ? initial : value);
  }

  /**
   * The value a rule shows while the user has not chosen one: the engine's default or, for a rule
   * the defaults leave off (such as {@code line-breaks-after-println}), the zero of its type. Every
   * rule with a value then brings one, so the UI shows its field and sends it back when the rule is
   * turned on; without it, that {@code PUT} would fail with "needs a value". A text has no zero: it
   * stays {@code null}.
   */
  private static Object initialValue(RuleSpec spec, Map<String, Object> defaults) {
    Object defaultValue = spec.hasValue() ? defaults.get(spec.valueKey()) : null;
    if (defaultValue != null) {
      return defaultValue;
    }
    return switch (spec.valueType()) {
      case INTEGER -> 0;
      case BOOLEAN -> false;
      case TEXT, NONE -> null;
    };
  }

  /**
   * A rule is on by default if the defaults have it. A flag with a parameter is on if its flag is;
   * a rule with its own value is on whatever the value is ({@code spaceBeforeColon: false} applies:
   * it removes the space).
   */
  private static boolean isOnByDefault(RuleSpec spec, Map<String, Object> defaults) {
    Object value = defaults.get(spec.id());
    if (value == null) {
      return false;
    }
    return spec.id().equals(spec.valueKey()) || !Boolean.FALSE.equals(value);
  }

  private static RuleSpec specFor(
      Rule rule, RuleKind kind, Map<String, RuleSpec> specs, Set<String> seen) {
    if (rule == null || rule.id() == null || rule.id().isBlank()) {
      throw new InvalidRulesException("Every rule needs an id");
    }
    if (rule.isActive() == null) {
      throw new InvalidRulesException("Rule " + rule.id() + " needs isActive");
    }
    RuleSpec spec = specs.get(rule.id());
    if (spec == null) {
      throw new InvalidRulesException("Unknown " + label(kind) + " rule: " + rule.id());
    }
    if (!seen.add(rule.id())) {
      throw new InvalidRulesException("Rule " + rule.id() + " appears more than once");
    }
    return spec;
  }

  /**
   * The value to save: the one sent if it has the right type, or the default if none was sent. A
   * rule without a value ignores whatever is sent.
   */
  private static Object checkedValue(Rule rule, RuleSpec spec, Map<String, Object> defaults) {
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
  private static Object parse(RuleSpec spec, String saved) {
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

  private List<RuleSpec> specs(RuleKind kind) {
    return kind == RuleKind.LINT ? engine.lintRuleSpecs() : engine.formatRuleSpecs();
  }

  private Map<String, Object> defaults(RuleKind kind) {
    return kind == RuleKind.LINT ? engine.defaultLintRules() : engine.defaultFormatRules();
  }

  private static String label(RuleKind kind) {
    return kind == RuleKind.LINT ? "lint" : "formatting";
  }
}
