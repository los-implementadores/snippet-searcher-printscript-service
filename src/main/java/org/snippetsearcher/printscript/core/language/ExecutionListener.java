package org.snippetsearcher.printscript.core.language;

/**
 * Receives what an {@link InteractiveRun} does, as it happens. Called from the run's own threads
 * (and from the caller's, on {@link InteractiveRun#cancel()}), one call at a time: never two at
 * once, and nothing after {@link #onFinished}.
 */
public interface ExecutionListener {

  /** The snippet printed a line ({@code println}, or the prompt of {@code readInput}). */
  void onOutput(String line);

  /**
   * The snippet stopped at {@code readInput} and waits for {@link InteractiveRun#input}. The prompt
   * already came through {@link #onOutput}: it is here only so the caller can show it next to the
   * box.
   */
  void onInputRequested(String prompt);

  /**
   * The run ended: to the end, with an error of the snippet or past a limit. {@link
   * ExecutionResult#outputs()} repeats every line sent to {@link #onOutput}. Called exactly once.
   */
  void onFinished(ExecutionResult result);
}
