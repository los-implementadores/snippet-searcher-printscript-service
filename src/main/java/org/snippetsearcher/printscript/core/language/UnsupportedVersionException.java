package org.snippetsearcher.printscript.core.language;

import org.snippetsearcher.printscript.core.shared.BadRequestException;

/** The snippet asks for a language version this service does not know. */
public class UnsupportedVersionException extends BadRequestException {

  public UnsupportedVersionException(String message) {
    super(message);
  }
}
