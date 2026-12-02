package org.snippetsearcher.printscript.core.storage;

/**
 * The storage did not answer, took too long or failed (5xx), reading or writing. It is not the
 * message's fault, so it is retried.
 */
public class SourceUnavailableException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public SourceUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }

  public SourceUnavailableException(String message) {
    super(message);
  }
}
