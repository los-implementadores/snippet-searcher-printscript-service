package org.snippetsearcher.printscript.core.language;

import java.io.FilterReader;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;

/**
 * PrintScript's lexer turns an {@link IOException} of its reader into a syntax error. Reading a
 * snippet from the network can fail halfway, and that must not be published as an error of the
 * snippet: this reader keeps the failure so it can be thrown again as what it is.
 */
final class TrackedReader extends FilterReader {

  private IOException failure;

  TrackedReader(Reader source) {
    super(source);
  }

  @Override
  public int read() throws IOException {
    try {
      return super.read();
    } catch (IOException e) {
      failure = e;
      throw e;
    }
  }

  @Override
  public int read(char[] buffer, int offset, int length) throws IOException {
    try {
      return super.read(buffer, offset, length);
    } catch (IOException e) {
      failure = e;
      throw e;
    }
  }

  /** Closing is up to the caller, who opened the source. */
  @Override
  public void close() {
    // The source is not ours to close.
  }

  void rethrowReadFailure() {
    if (failure != null) {
      throw new UncheckedIOException("Could not read the snippet", failure);
    }
  }
}
