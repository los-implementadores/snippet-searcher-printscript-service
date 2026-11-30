package org.snippetsearcher.printscript.language;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.printscript.interpreter.ExecutionException;
import org.printscript.interpreter.ExecutionIo;
import org.printscript.interpreter.semantic.SemanticException;
import org.printscript.rules.RuleConfig;
import org.printscript.rules.RuleDefinition;
import org.printscript.rules.RuleValue;
import org.printscript.runner.LanguageServices;
import org.printscript.runner.LanguageVersion;
import org.printscript.source.Position;
import org.printscript.source.PrintScriptException;
import org.springframework.stereotype.Component;

/**
 * {@link LanguageEngine} backed by the PrintScript library. The only class of the service that
 * imports {@code org.printscript}.
 *
 * <p>PrintScript's services are stateless (each call builds its own lexer, parser and analyzers),
 * so one instance serves concurrent requests.
 */
@Component
public class PrintScriptEngine implements LanguageEngine {

  private final LanguageServices services = LanguageServices.printScript();

  @Override
  public List<Violation> validate(String content, String version) {
    LanguageVersion languageVersion = parseVersion(version);
    try {
      services.validation().validate(new StringReader(content), languageVersion);
      return List.of();
    } catch (PrintScriptException e) {
      return List.of(toViolation(e));
    }
  }

  @Override
  public List<Violation> lint(String content, String version, Map<String, Object> rules) {
    LanguageVersion languageVersion = parseVersion(version);
    RuleConfig config = RuleConfig.of(rules);
    try {
      return services
          .analysis()
          .analyze(new StringReader(content), languageVersion, config)
          .stream()
          .map(PrintScriptEngine::toViolation)
          .toList();
    } catch (PrintScriptException e) {
      return List.of(toViolation(e));
    } catch (IllegalArgumentException e) {
      throw new InvalidRulesException("Invalid lint rules: " + e.getMessage());
    }
  }

  @Override
  public String format(String content, String version, Map<String, Object> rules) {
    LanguageVersion languageVersion = parseVersion(version);
    RuleConfig config = RuleConfig.of(rules);
    StringWriter target = new StringWriter();
    try {
      services.formatting().format(new StringReader(content), languageVersion, config, target);
      return target.toString();
    } catch (PrintScriptException e) {
      throw new InvalidSnippetException(toViolation(e));
    } catch (IllegalArgumentException e) {
      throw new InvalidRulesException("Invalid formatting rules: " + e.getMessage());
    }
  }

  @Override
  public ExecutionResult run(
      String content, String version, List<String> inputs, Map<String, String> env) {
    LanguageVersion languageVersion = parseVersion(version);
    Iterator<String> pendingInputs = List.copyOf(inputs).iterator();
    List<String> outputs = new ArrayList<>();
    ExecutionIo io =
        new ExecutionIo(
            prompt -> pendingInputs.hasNext() ? pendingInputs.next() : null,
            env::get,
            outputs::add);
    try {
      services.execution().execute(new StringReader(content), languageVersion, io);
      return new ExecutionResult(outputs, List.of());
    } catch (PrintScriptException e) {
      return new ExecutionResult(outputs, List.of(toViolation(e)));
    }
  }

  @Override
  public Map<String, Object> defaultLintRules() {
    return toMap(services.analysis().defaultRules(), services.analysis().rules());
  }

  @Override
  public Map<String, Object> defaultFormatRules() {
    return toMap(services.formatting().defaultRules(), services.formatting().rules());
  }

  @Override
  public List<RuleSpec> lintRuleSpecs() {
    return toSpecs(services.analysis().rules());
  }

  @Override
  public List<RuleSpec> formatRuleSpecs() {
    return toSpecs(services.formatting().rules());
  }

  private static LanguageVersion parseVersion(String version) {
    try {
      return LanguageVersion.fromLabel(version);
    } catch (IllegalArgumentException e) {
      throw new UnsupportedVersionException(e.getMessage());
    }
  }

  private static Violation toViolation(org.printscript.analyzer.violation.Violation violation) {
    Position position = violation.position();
    return new Violation(violation.rule(), violation.message(), line(position), column(position));
  }

  private static Violation toViolation(PrintScriptException error) {
    Position position = error.getPosition();
    return new Violation(errorRule(error), error.getMessage(), line(position), column(position));
  }

  private static String errorRule(PrintScriptException error) {
    if (error instanceof SemanticException) {
      return SEMANTIC_ERROR;
    }
    if (error instanceof ExecutionException) {
      return RUNTIME_ERROR;
    }
    return SYNTAX_ERROR;
  }

  private static int line(Position position) {
    return position == null ? 0 : position.getStartLine();
  }

  private static int column(Position position) {
    return position == null ? 0 : position.getStartColumn();
  }

  /**
   * {@link RuleConfig} only answers by key, so the keys are taken from the rules that exist: each
   * rule's own key, its aliases and its parameters.
   */
  private static Map<String, Object> toMap(RuleConfig config, List<RuleDefinition> definitions) {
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

  private static List<RuleSpec> toSpecs(List<RuleDefinition> definitions) {
    return definitions.stream().map(PrintScriptEngine::toSpec).toList();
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
