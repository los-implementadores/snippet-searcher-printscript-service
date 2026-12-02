package org.snippetsearcher.printscript.core.language;

/** The snippet does not compile, so the operation (formatting, for example) cannot be done. */
public class InvalidSnippetException extends RuntimeException {

  private final transient Violation violation;

  public InvalidSnippetException(Violation violation) {
    super(violation.message());
    this.violation = violation;
  }

  public Violation getViolation() {
    return violation;
  }
}
