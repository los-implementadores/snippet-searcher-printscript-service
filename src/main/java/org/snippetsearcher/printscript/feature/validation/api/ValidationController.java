package org.snippetsearcher.printscript.feature.validation.api;

import jakarta.validation.Valid;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Validates a snippet before the snippets service saves it. It is the only synchronous call between
 * the two services, made with the user's token.
 *
 * <p>An invalid snippet is not an error of the request: it answers 200 with the violations. A
 * malformed request (no {@code content}, an unknown version) answers 400.
 */
@RestController
public class ValidationController {

  private final LanguageEngine engine;

  public ValidationController(LanguageEngine engine) {
    this.engine = engine;
  }

  @PostMapping("/validate")
  public ValidationResponse validate(@Valid @RequestBody ValidationRequest request) {
    return new ValidationResponse(engine.validate(request.content(), request.version()));
  }
}
