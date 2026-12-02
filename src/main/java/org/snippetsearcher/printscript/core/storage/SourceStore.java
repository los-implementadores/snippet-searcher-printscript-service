package org.snippetsearcher.printscript.core.storage;

import java.io.Reader;
import java.nio.file.Path;

/**
 * Reads a snippet's code from the blob storage, and writes its formatted version, by the keys that
 * come in an event (claim check, snippet-searcher-infra ADR-001). The code is read and written as a
 * stream: it is never whole in memory.
 */
public interface SourceStore {

  /**
   * Opens the code stored under the key. The caller closes the reader, which also releases the
   * connection.
   *
   * @throws SourceNotFoundException if nothing is stored under the key (the snippet was deleted)
   * @throws SourceUnavailableException if the storage could not be read; trying again later may
   *     work
   */
  Reader open(ContentKey key);

  /**
   * Stores the file, UTF-8 text, under the key, replacing what was there.
   *
   * @throws SourceUnavailableException if the storage did not take it; trying again later may work
   */
  void write(ContentKey key, Path content);
}
