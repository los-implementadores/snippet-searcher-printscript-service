package org.snippetsearcher.printscript.core.language;

import org.snippetsearcher.printscript.core.shared.BadRequestException;

/** A rule configuration has a value its rule does not accept. */
public class InvalidRulesException extends BadRequestException {

  public InvalidRulesException(String message) {
    super(message);
  }
}
