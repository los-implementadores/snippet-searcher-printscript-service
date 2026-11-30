package org.snippetsearcher.printscript.language;

import org.snippetsearcher.printscript.shared.BadRequestException;

/** A rule configuration has a value its rule does not accept. */
public class InvalidRulesException extends BadRequestException {

  public InvalidRulesException(String message) {
    super(message);
  }
}
