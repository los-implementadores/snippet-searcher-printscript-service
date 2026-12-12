package org.snippetsearcher.printscript.feature.testing;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.snippetsearcher.printscript.core.language.ExecutionResult;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.language.Violation;
import org.snippetsearcher.printscript.feature.testing.api.TestRunRequest;
import org.snippetsearcher.printscript.feature.testing.api.TestRunResponse;
import org.springframework.stereotype.Service;

/**
 * Runs a snippet with the inputs of a test case and compares what it prints with the expected
 * outputs, line by line and in order.
 *
 * <p>The test fails if the snippet stops with an error (missing inputs among them), goes past an
 * execution limit, or prints something else. The prompts of {@code readInput} are part of the
 * output, as on a console.
 */
@Service
public class TestRunner {

  private final LanguageEngine engine;

  public TestRunner(LanguageEngine engine) {
    this.engine = engine;
  }

  public TestRunResponse run(TestRunRequest request) {
    return run(
        request.content(),
        request.version(),
        request.inputs(),
        request.expectedOutputs(),
        request.env());
  }

  /**
   * {@link #run(TestRunRequest)} telling {@code onOutput} each line as soon as the snippet prints
   * it (US 9). If {@code onOutput} throws (the client left), the run stops.
   */
  public TestRunResponse run(TestRunRequest request, Consumer<String> onOutput) {
    return judge(
        request.expectedOutputs(),
        engine.run(
            request.content(), request.version(), request.inputs(), request.env(), onOutput));
  }

  /**
   * Runs one test of a snippet whose code is already in memory: the execution timeout must not
   * count the time it took to download it.
   *
   * @throws org.snippetsearcher.printscript.core.language.UnsupportedVersionException if the
   *     version is unknown
   */
  public TestRunResponse run(
      String content,
      String version,
      List<String> inputs,
      List<String> expectedOutputs,
      Map<String, String> env) {
    return judge(expectedOutputs, engine.run(content, version, inputs, env));
  }

  /**
   * @throws org.snippetsearcher.printscript.core.language.UnsupportedVersionException if the
   *     version is unknown
   */
  public void requireVersion(String version) {
    engine.requireVersion(version);
  }

  private static TestRunResponse judge(List<String> expectedOutputs, ExecutionResult result) {
    List<String> outputs = result.outputs();
    if (!result.succeeded()) {
      return TestRunResponse.fail(outputs, describe(result.errors().getFirst()));
    }
    String mismatch = compare(expectedOutputs, outputs);
    return mismatch == null
        ? TestRunResponse.success(outputs)
        : TestRunResponse.fail(outputs, mismatch);
  }

  private static String describe(Violation error) {
    return error.rule() + ": " + error.message();
  }

  /** The first difference between the expected and the actual outputs, or null if there is none. */
  private static String compare(List<String> expected, List<String> actual) {
    int common = Math.min(expected.size(), actual.size());
    for (int i = 0; i < common; i++) {
      if (!expected.get(i).equals(actual.get(i))) {
        return "Output "
            + (i + 1)
            + ": expected \""
            + expected.get(i)
            + "\" but got \""
            + actual.get(i)
            + "\"";
      }
    }
    if (expected.size() != actual.size()) {
      return "Expected " + expected.size() + " outputs but got " + actual.size();
    }
    return null;
  }
}
