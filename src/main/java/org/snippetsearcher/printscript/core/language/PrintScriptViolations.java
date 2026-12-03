package org.snippetsearcher.printscript.core.language;

import org.printscript.interpreter.ExecutionException;
import org.printscript.interpreter.semantic.SemanticException;
import org.printscript.source.Position;
import org.printscript.source.PrintScriptException;

/** Turns PrintScript's violations and errors into the port's {@link Violation}. */
final class PrintScriptViolations {

  private PrintScriptViolations() {}

  static Violation of(org.printscript.analyzer.violation.Violation violation) {
    Position position = violation.position();
    return new Violation(violation.rule(), violation.message(), line(position), column(position));
  }

  static Violation of(PrintScriptException error) {
    Position position = error.getPosition();
    return new Violation(errorRule(error), error.getMessage(), line(position), column(position));
  }

  private static String errorRule(PrintScriptException error) {
    if (error instanceof SemanticException) {
      return LanguageEngine.SEMANTIC_ERROR;
    }
    if (error instanceof ExecutionException) {
      return LanguageEngine.RUNTIME_ERROR;
    }
    return LanguageEngine.SYNTAX_ERROR;
  }

  private static int line(Position position) {
    return position == null ? 0 : position.getStartLine();
  }

  private static int column(Position position) {
    return position == null ? 0 : position.getStartColumn();
  }
}
