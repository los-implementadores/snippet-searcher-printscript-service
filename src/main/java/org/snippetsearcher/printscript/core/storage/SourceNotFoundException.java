package org.snippetsearcher.printscript.core.storage;

/** Nothing is stored under the key: the snippet was deleted after the event was published. */
public class SourceNotFoundException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public SourceNotFoundException(ContentKey key) {
    super("No code stored at " + key.container() + "/" + key.key());
  }
}
