package org.snippetsearcher.printscript.feature.testing.messaging;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.snippetsearcher.printscript.feature.testing.api.TestRunResponse;

/**
 * {@code tests-finished} to {@code printscript.out}: the result of every test of one revision of a
 * snippet, in the order they came.
 *
 * @param revision the one received, so snippets can discard results of older revisions
 */
public record TestsFinished(String snippetId, long revision, List<TestResult> results) {

  public static final String TYPE = "tests-finished";

  /**
   * The outcome of one test, as {@code POST /tests/run} answers it.
   *
   * @param result {@code "success"} or {@code "fail"}
   * @param outputs what the snippet printed, up to the end or to the error
   * @param error why it failed; absent on success
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record TestResult(
      String testId, TestRunResponse.Result result, List<String> outputs, String error) {

    public static TestResult of(String testId, TestRunResponse response) {
      return new TestResult(testId, response.result(), response.outputs(), response.error());
    }
  }
}
