package org.snippetsearcher.printscript.feature.testing.messaging;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import org.snippetsearcher.printscript.core.storage.ContentKey;

/**
 * {@code snippet-needs-tests} from {@code snippets.out}: the snippet or its tests changed, so every
 * test has to run again (US 16). The code comes by reference; the tests are small and come in the
 * event.
 *
 * @param contentKey where the code is in the asset service (claim check)
 * @param revision echoed in {@code tests-finished}, so snippets can discard older results
 */
public record SnippetNeedsTests(
    @NotBlank String snippetId,
    @NotBlank String ownerId,
    @NotBlank String language,
    @NotBlank String version,
    @NotNull @Valid ContentKey contentKey,
    @NotNull Long revision,
    @NotNull List<@Valid @NotNull TestToRun> tests) {

  /**
   * One test case.
   *
   * @param inputs what {@code readInput} returns, in order; empty if not sent
   * @param expectedOutputs the lines the snippet has to print, in order; empty if not sent
   */
  public record TestToRun(
      @NotBlank String testId,
      List<@NotNull String> inputs,
      List<@NotNull String> expectedOutputs) {

    public TestToRun {
      inputs = inputs == null ? List.of() : inputs;
      expectedOutputs = expectedOutputs == null ? List.of() : expectedOutputs;
    }
  }
}
