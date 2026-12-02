package org.snippetsearcher.printscript.feature.testing.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * The outcome of a test case, as the UI shows it ({@code "success" | "fail"}).
 *
 * @param outputs what the snippet printed, up to the end or to the error
 * @param error why it failed; absent on success
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TestRunResponse(Result result, List<String> outputs, String error) {

  /** Whether the snippet printed exactly the expected outputs and ran to the end. */
  public enum Result {
    @JsonProperty("success")
    SUCCESS,
    @JsonProperty("fail")
    FAIL
  }

  public TestRunResponse {
    outputs = List.copyOf(outputs);
  }

  public static TestRunResponse success(List<String> outputs) {
    return new TestRunResponse(Result.SUCCESS, outputs, null);
  }

  public static TestRunResponse fail(List<String> outputs, String error) {
    return new TestRunResponse(Result.FAIL, outputs, error);
  }
}
