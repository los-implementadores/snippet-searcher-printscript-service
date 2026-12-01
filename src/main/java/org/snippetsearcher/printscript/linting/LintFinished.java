package org.snippetsearcher.printscript.linting;

import java.util.List;
import org.snippetsearcher.printscript.language.Violation;

/**
 * {@code lint-finished} to {@code printscript.out}: the result of linting one revision of a
 * snippet. An empty list means the snippet follows its owner's rules.
 *
 * @param revision the one received, so snippets can discard results of older revisions
 */
public record LintFinished(String snippetId, long revision, List<LintViolation> violations) {

  public static final String TYPE = "lint-finished";

  /** A broken rule, or the error that stops the snippet from compiling. */
  public record LintViolation(String rule, String message, int line, int column) {

    static LintViolation of(Violation violation) {
      return new LintViolation(
          violation.rule(), violation.message(), violation.line(), violation.column());
    }
  }
}
