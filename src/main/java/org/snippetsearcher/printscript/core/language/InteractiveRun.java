package org.snippetsearcher.printscript.core.language;

/**
 * A snippet running while its user types the inputs (US 10). Started by {@link
 * LanguageEngine#start}; what it prints and when it asks for an input arrive at its {@link
 * ExecutionListener}.
 */
public interface InteractiveRun {

  /**
   * What the next {@code readInput} returns. An input sent before the snippet asks for it waits for
   * it, as if typed ahead. Ignored once the run has finished.
   */
  void input(String value);

  /**
   * Stops the run, for instance because its user left. The listener gets {@link
   * ExecutionListener#onFinished} with a {@link LanguageEngine#CANCELLED} error, unless the run had
   * already finished.
   */
  void cancel();
}
