package org.snippetsearcher.printscript.feature.testing.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;

/**
 * A test case of a snippet.
 *
 * @param version the PrintScript version, such as {@code 1.0} or {@code 1.1}
 * @param inputs what {@code readInput} returns, in order; empty if not sent
 * @param expectedOutputs the lines the snippet has to print, in order; empty if not sent
 * @param env the variables {@code readEnv} sees; empty if not sent. The service's own environment
 *     is never visible to a snippet
 */
public record TestRunRequest(
    @NotNull String content,
    @NotBlank String version,
    List<@NotNull String> inputs,
    List<@NotNull String> expectedOutputs,
    Map<@NotNull String, @NotNull String> env) {

  public TestRunRequest {
    inputs = inputs == null ? List.of() : inputs;
    expectedOutputs = expectedOutputs == null ? List.of() : expectedOutputs;
    env = env == null ? Map.of() : env;
  }
}
