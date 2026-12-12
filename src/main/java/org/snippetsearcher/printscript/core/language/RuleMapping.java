package org.snippetsearcher.printscript.core.language;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.printscript.rules.RuleConfig;
import org.printscript.rules.RuleDefinition;
import org.printscript.rules.RuleValue;

/** Turns PrintScript's rule definitions and configs into the service's own types. */
final class RuleMapping {

  private RuleMapping() {}

  /**
   * {@link RuleConfig} only answers by key, so the keys are taken from the rules that exist: each
   * rule's own key, its aliases and its parameters.
   */
  static Map<String, Object> toMap(RuleConfig config, List<RuleDefinition> definitions) {
    Map<String, Object> values = new LinkedHashMap<>();
    for (RuleDefinition definition : definitions) {
      List<String> keys = new ArrayList<>();
      keys.add(definition.key());
      keys.addAll(definition.aliases());
      definition.parameters().forEach(parameter -> keys.add(parameter.key()));
      for (String key : keys) {
        config.get(key).ifPresent(value -> values.put(key, value));
      }
    }
    return Collections.unmodifiableMap(values);
  }

  static List<RuleSpec> toSpecs(List<RuleDefinition> definitions) {
    return definitions.stream().map(RuleMapping::toSpec).toList();
  }

  /**
   * A flag with a parameter (the naming convention and its format) keeps its value in the
   * parameter; any other rule with a value keeps it under its own key.
   */
  private static RuleSpec toSpec(RuleDefinition definition) {
    List<RuleDefinition.Parameter> parameters = definition.parameters();
    if (parameters.size() > 1) {
      throw new IllegalStateException(
          "Rules with more than one parameter are not supported: " + definition.key());
    }
    if (!parameters.isEmpty()) {
      RuleDefinition.Parameter parameter = parameters.get(0);
      return new RuleSpec(definition.key(), valueType(parameter.value()), parameter.key());
    }
    if (definition.value() == RuleValue.FLAG) {
      return RuleSpec.flag(definition.key());
    }
    return new RuleSpec(definition.key(), valueType(definition.value()), definition.key());
  }

  private static RuleSpec.ValueType valueType(RuleValue value) {
    return switch (value) {
      case FLAG, BOOLEAN -> RuleSpec.ValueType.BOOLEAN;
      case INTEGER -> RuleSpec.ValueType.INTEGER;
      case TEXT -> RuleSpec.ValueType.TEXT;
    };
  }
}
