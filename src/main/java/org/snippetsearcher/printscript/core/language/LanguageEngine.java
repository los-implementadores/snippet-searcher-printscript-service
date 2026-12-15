package org.snippetsearcher.printscript.core.language;

import java.io.Reader;
import java.io.Writer;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * What the service needs from a snippet language. The rest of the service depends on this port and
 * never on PrintScript's classes, so it can be tested with a fake and a change in the library stays
 * in its adapter ({@link PrintScriptEngine}).
 *
 * <p>Rules are plain maps, as they come in JSON and as they are stored: each key turns on or
 * configures a rule. Unknown keys are ignored.
 *
 * <p>The language is fail-fast: it stops at the first syntax, semantic or runtime error, so the
 * lists of errors below have at most one element.
 */
public interface LanguageEngine {

  /** Rule of a {@link Violation} for a lexical or syntax error. */
  String SYNTAX_ERROR = "syntax-error";

  /** Rule of a {@link Violation} for a semantic error (types, undeclared variables...). */
  String SEMANTIC_ERROR = "semantic-error";

  /** Rule of a {@link Violation} for an error while running the snippet. */
  String RUNTIME_ERROR = "runtime-error";

  /**
   * Rule of a {@link Violation} for a run that took longer than {@link ExecutionLimits#timeout}.
   */
  String TIMEOUT = "timeout";

  /**
   * Rule of a {@link Violation} for a run that printed more than {@link
   * ExecutionLimits#maxOutputs}.
   */
  String OUTPUT_LIMIT = "output-limit";

  /**
   * Rule of a {@link Violation} for an {@link InteractiveRun} whose user did not send an input
   * within {@link ExecutionLimits#inputTimeout}.
   */
  String INPUT_TIMEOUT = "input-timeout";

  /** Rule of a {@link Violation} for an {@link InteractiveRun} stopped with {@code cancel()}. */
  String CANCELLED = "cancelled";

  /**
   * Checks syntax and semantics without running the snippet.
   *
   * @return empty if the snippet is valid; otherwise the first error, and only that one
   * @throws UnsupportedVersionException if the version is unknown
   */
  List<Violation> validate(String content, String version);

  /**
   * Runs the linter with the given rules.
   *
   * @return the rules the snippet breaks, or only the error if it does not compile
   * @throws UnsupportedVersionException if the version is unknown
   * @throws InvalidRulesException if a rule has a value it does not accept
   */
  List<Violation> lint(String content, String version, Map<String, Object> rules);

  /**
   * {@link #lint(String, String, Map)} reading the snippet as it goes, without holding it whole in
   * memory. The caller closes the reader.
   *
   * @throws java.io.UncheckedIOException if reading the source fails: that is not an error of the
   *     snippet, so it is never returned as a violation
   */
  List<Violation> lint(Reader source, String version, Map<String, Object> rules);

  /**
   * Formats the snippet with the given rules.
   *
   * @throws InvalidSnippetException if the snippet does not compile
   * @throws UnsupportedVersionException if the version is unknown
   * @throws InvalidRulesException if a rule has a value it does not accept
   */
  String format(String content, String version, Map<String, Object> rules);

  /**
   * {@link #format(String, String, Map)} reading the snippet and writing the result as it goes. The
   * caller closes both.
   *
   * @throws java.io.UncheckedIOException if reading the source or writing the target fails
   */
  void format(Reader source, String version, Map<String, Object> rules, Writer target);

  /**
   * Checks that the linter accepts these rules, without a snippet. A value the engine rejects (an
   * unknown naming convention, say) fails here, when the user saves it, and not in every lint that
   * comes after.
   *
   * @throws InvalidRulesException if a rule has a value it does not accept
   */
  void checkLintRules(Map<String, Object> rules);

  /**
   * {@link #checkLintRules} for the formatter.
   *
   * @throws InvalidRulesException if a rule has a value it does not accept
   */
  void checkFormatRules(Map<String, Object> rules);

  /**
   * Runs the snippet within the {@link ExecutionLimits}. Going past one of them is not an
   * exception: the result keeps what was printed until then and has a {@link #TIMEOUT} or {@link
   * #OUTPUT_LIMIT} error.
   *
   * @param inputs what {@code readInput} returns, in order; reading past the last one is a runtime
   *     error
   * @param env the only variables {@code readEnv} sees. Never the environment of the process: a
   *     snippet must not be able to read the service's secrets
   * @throws UnsupportedVersionException if the version is unknown
   */
  default ExecutionResult run(
      String content, String version, List<String> inputs, Map<String, String> env) {
    // Nobody watches this run as it goes (a no-op: printed lines are never null)
    return run(content, version, inputs, env, Objects::requireNonNull);
  }

  /**
   * {@link #run(String, String, List, Map)} telling {@code onOutput} each line as soon as the
   * snippet prints it, prompts of {@code readInput} included, so the caller can show the run as it
   * goes (US 9). {@code onOutput} runs on the thread of the run: if it throws, the run stops there
   * and this method throws the same exception.
   *
   * @throws UnsupportedVersionException if the version is unknown
   */
  ExecutionResult run(
      String content,
      String version,
      List<String> inputs,
      Map<String, String> env,
      Consumer<String> onOutput);

  /**
   * Fails fast on an unknown version, before starting anything that cannot answer a 400 anymore (a
   * stream that already sent its headers).
   *
   * @throws UnsupportedVersionException if the version is unknown
   */
  void requireVersion(String version);

  /**
   * Starts the snippet and returns at once: it runs on its own thread, telling the listener what it
   * prints, and stops at each {@code readInput} until {@link InteractiveRun#input} (US 10). Same
   * limits as {@link #run}, where {@link ExecutionLimits#timeout} does not count the time waiting
   * for inputs, plus {@link ExecutionLimits#inputTimeout} for each input.
   *
   * <p>A snippet that does not compile also finishes through the listener, with its error.
   *
   * @param env the only variables {@code readEnv} sees, as in {@link #run}
   * @throws UnsupportedVersionException if the version is unknown; nothing was started
   */
  InteractiveRun start(
      String content, String version, Map<String, String> env, ExecutionListener listener);

  /** The lint rules used when a user has not configured any. */
  Map<String, Object> defaultLintRules();

  /** The formatting rules used when a user has not configured any. */
  Map<String, Object> defaultFormatRules();

  /** Every lint rule the engine knows, in the order it applies them. */
  List<RuleSpec> lintRuleSpecs();

  /** Every formatting rule the engine knows, in the order it applies them. */
  List<RuleSpec> formatRuleSpecs();

  /**
   * Version of the library behind the engine (the parser, the linter, the formatter...), e.g.
   * {@code 2.0.0}. Not to be confused with the language versions a snippet is written in ({@code
   * 1.0}, {@code 1.1}): a new engine version can change results for the same snippet, so every
   * snippet has to be checked again (issue #12).
   */
  String engineVersion();

  /**
   * The language this engine serves: its name, its file extension and the versions a snippet can be
   * written in. Every {@link UnsupportedVersionException} lists these same versions.
   */
  LanguageInfo language();
}
