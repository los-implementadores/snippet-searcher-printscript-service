package org.snippetsearcher.printscript.storage;

import java.io.Reader;

/**
 * Reads a snippet's code from the blob storage, by the key that comes in an event (claim check,
 * snippet-searcher-infra ADR-001). The code is read as a stream: it is never whole in memory.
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
}
