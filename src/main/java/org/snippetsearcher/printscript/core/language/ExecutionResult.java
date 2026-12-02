package org.snippetsearcher.printscript.core.language;

import java.util.List;

/**
 * What a run printed and, if it failed, why.
 *
 * @param outputs the {@code println} lines (and {@code readInput} prompts) in order, up to the
 *     error
 * @param errors empty if the snippet ran to the end; otherwise the one error that stopped it
 */
public record ExecutionResult(List<String> outputs, List<Violation> errors) {

  public ExecutionResult {
    outputs = List.copyOf(outputs);
    errors = List.copyOf(errors);
  }

  public boolean succeeded() {
    return errors.isEmpty();
  }
}
