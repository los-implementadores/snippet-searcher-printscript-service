package org.snippetsearcher.printscript.core.language;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.printscript.interpreter.ExecutionIo;
import org.printscript.rules.RuleConfig;
import org.printscript.rules.RuleDefinition;
import org.printscript.rules.RuleValue;
import org.printscript.runner.LanguageServices;
import org.printscript.runner.LanguageVersion;
import org.printscript.source.PrintScriptException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * {@link LanguageEngine} backed by the PrintScript library. The only class of the service that
 * imports {@code org.printscript}.
 *
 * <p>PrintScript's services are stateless (each call builds its own lexer, parser and analyzers),
 * so one instance serves concurrent requests. Runs are limited by {@link ExecutionLimits}.
 */
@Component
public class PrintScriptEngine implements LanguageEngine {

  private static final String VERSION_RESOURCE = "printscript-version.properties";

  private static final String ENGINE_VERSION = readEngineVersion();

  private final LanguageServices services = LanguageServices.printScript();

  private final ExecutionLimits limits;

  /** Each run gets its own thread, so a run that goes past the timeout can be left behind. */
  private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

  /** With the {@link ExecutionLimits#defaults() default limits}. */
  public PrintScriptEngine() {
    this(ExecutionLimits.defaults());
  }

  @Autowired
  public PrintScriptEngine(ExecutionLimits limits) {
    this.limits = limits;
  }

  @Override
  public List<Violation> validate(String content, String version) {
    LanguageVersion languageVersion = parseVersion(version);
    try {
      services.validation().validate(new StringReader(content), languageVersion);
      return List.of();
    } catch (PrintScriptException e) {
      return List.of(PrintScriptViolations.of(e));
    }
  }

  @Override
  public List<Violation> lint(String content, String version, Map<String, Object> rules) {
    return lint(new StringReader(content), version, rules);
  }

  @Override
  public List<Violation> lint(Reader source, String version, Map<String, Object> rules) {
    LanguageVersion languageVersion = parseVersion(version);
    RuleConfig config = RuleConfig.of(rules);
    TrackedReader reader = new TrackedReader(source);
    try {
      return services.analysis().analyze(reader, languageVersion, config).stream()
          .map(PrintScriptViolations::of)
          .toList();
    } catch (PrintScriptException e) {
      reader.rethrowReadFailure();
      return List.of(PrintScriptViolations.of(e));
    } catch (IllegalArgumentException e) {
      throw new InvalidRulesException("Invalid lint rules: " + e.getMessage());
    }
  }

  @Override
  public String format(String content, String version, Map<String, Object> rules) {
    StringWriter target = new StringWriter();
    format(new StringReader(content), version, rules, target);
    return target.toString();
  }

  @Override
  public void format(Reader source, String version, Map<String, Object> rules, Writer target) {
    LanguageVersion languageVersion = parseVersion(version);
    RuleConfig config = RuleConfig.of(rules);
    TrackedReader reader = new TrackedReader(source);
    try {
      services.formatting().format(reader, languageVersion, config, target);
    } catch (PrintScriptException e) {
      reader.rethrowReadFailure();
      throw new InvalidSnippetException(PrintScriptViolations.of(e));
    } catch (IllegalArgumentException e) {
      throw new InvalidRulesException("Invalid formatting rules: " + e.getMessage());
    }
  }

  @Override
  public ExecutionResult run(
      String content, String version, List<String> inputs, Map<String, String> env) {
    LanguageVersion languageVersion = parseVersion(version);
    Run run = new Run(inputs, env, limits.maxOutputs());
    Future<ExecutionResult> execution =
        executor.submit(() -> run.execute(services, content, languageVersion));
    try {
      return execution.get(limits.timeout().toMillis(), TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
      run.stop();
      execution.cancel(true);
      return run.stopped(
          new Violation(
              TIMEOUT,
              "The snippet took longer than " + limits.timeout().toMillis() + " ms",
              0,
              0));
    } catch (InterruptedException e) {
      run.stop();
      execution.cancel(true);
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while running a snippet", e);
    } catch (java.util.concurrent.ExecutionException e) {
      if (e.getCause() instanceof RuntimeException cause) {
        throw cause;
      }
      throw new IllegalStateException("Unexpected error while running a snippet", e.getCause());
    }
  }

  @Override
  public InteractiveRun start(
      String content, String version, Map<String, String> env, ExecutionListener listener) {
    LanguageVersion languageVersion = parseVersion(version);
    Map<String, String> variables = Map.copyOf(env);
    InteractiveSession session = new InteractiveSession(limits, listener);
    session.attach(
        executor.submit(() -> runInteractive(session, content, languageVersion, variables)));
    executor.submit(session::supervise);
    return session;
  }

  private void runInteractive(
      InteractiveSession session,
      String content,
      LanguageVersion version,
      Map<String, String> env) {
    ExecutionIo io = new ExecutionIo(session::readInput, env::get, session::print);
    try {
      services.execution().execute(new StringReader(content), version, io);
      session.complete(List.of());
    } catch (InteractiveSession.Stopped e) {
      // the session already finished and told its listener why
    } catch (PrintScriptException e) {
      if (!(e.getCause() instanceof InteractiveSession.Stopped)) {
        session.complete(List.of(PrintScriptViolations.of(e)));
      }
    }
  }

  @PreDestroy
  void shutdown() {
    executor.shutdownNow();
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

  /**
   * Read from {@value #VERSION_RESOURCE}, which the build fills in with {@code printScriptVersion}
   * from {@code build.gradle.kts}: PrintScript's jars have no {@code Implementation-Version} nor a
   * constant with it.
   */
  @Override
  public String engineVersion() {
    return ENGINE_VERSION;
  }

  private static String readEngineVersion() {
    Properties properties = new Properties();
    try (InputStream in = PrintScriptEngine.class.getResourceAsStream(VERSION_RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException(
            VERSION_RESOURCE + " is missing: it lives next to this class in src/main/resources");
      }
      properties.load(in);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    String version = properties.getProperty("version", "").strip();
    if (version.isEmpty() || version.contains("${")) {
      throw new IllegalStateException(
          VERSION_RESOURCE + " has no version: the build fills it in (processResources)");
    }
    return version;
  }

  private static LanguageVersion parseVersion(String version) {
    try {
      return LanguageVersion.fromLabel(version);
    } catch (IllegalArgumentException e) {
      throw new UnsupportedVersionException(e.getMessage());
    }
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

  /**
   * The state of one run. {@code readEnv} reads only the request's map: PrintScript's {@code
   * SystemEnvProvider} is never used, so a snippet cannot see the service's environment.
   *
   * <p>The limits are checked each time the snippet prints: PrintScript has no loops, so a snippet
   * that does not print ends soon on its own. Past the timeout the run is abandoned and its next
   * {@code println} stops it.
   */
  private static final class Run {

    private final Iterator<String> pendingInputs;
    private final Map<String, String> env;
    private final int maxOutputs;
    private final List<String> outputs = new ArrayList<>();
    private volatile boolean stopped;

    Run(List<String> inputs, Map<String, String> env, int maxOutputs) {
      this.pendingInputs = List.copyOf(inputs).iterator();
      this.env = Map.copyOf(env);
      this.maxOutputs = maxOutputs;
    }

    ExecutionResult execute(LanguageServices services, String content, LanguageVersion version) {
      ExecutionIo io = new ExecutionIo(prompt -> nextInput(), env::get, this::print);
      try {
        services.execution().execute(new StringReader(content), version, io);
        return new ExecutionResult(snapshot(), List.of());
      } catch (LimitReachedException e) {
        return stopped(e.violation);
      } catch (PrintScriptException e) {
        if (e.getCause() instanceof LimitReachedException limit) {
          return stopped(limit.violation);
        }
        return new ExecutionResult(snapshot(), List.of(PrintScriptViolations.of(e)));
      }
    }

    void stop() {
      stopped = true;
    }

    ExecutionResult stopped(Violation reason) {
      return new ExecutionResult(snapshot(), List.of(reason));
    }

    private String nextInput() {
      return pendingInputs.hasNext() ? pendingInputs.next() : null;
    }

    private void print(String line) {
      if (stopped) {
        throw new LimitReachedException(new Violation(TIMEOUT, "The snippet was stopped", 0, 0));
      }
      synchronized (outputs) {
        if (outputs.size() >= maxOutputs) {
          throw new LimitReachedException(
              new Violation(
                  OUTPUT_LIMIT, "The snippet printed more than " + maxOutputs + " lines", 0, 0));
        }
        outputs.add(line);
      }
    }

    private List<String> snapshot() {
      synchronized (outputs) {
        return List.copyOf(outputs);
      }
    }
  }

  /** Thrown from the output to stop a run that went past a limit. */
  private static final class LimitReachedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient Violation violation;

    LimitReachedException(Violation violation) {
      super(violation.message(), null, false, false);
      this.violation = violation;
    }
  }
}
