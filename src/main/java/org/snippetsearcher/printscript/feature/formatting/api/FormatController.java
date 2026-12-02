package org.snippetsearcher.printscript.feature.formatting.api;

import jakarta.validation.Valid;
import java.util.List;
import org.snippetsearcher.printscript.core.language.InvalidSnippetException;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.rules.RulesService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Formats a snippet with the formatting rules of the user in the token ({@code sub}). The UI calls
 * it when the user presses the format button and waits for the result.
 *
 * <p>A snippet that does not compile cannot be formatted: it answers 422 with the error, in the
 * same shape as {@code POST /validate}. A malformed request (no {@code content}, an unknown
 * version) answers 400.
 */
@RestController
public class FormatController {

  private final LanguageEngine engine;
  private final RulesService rules;

  public FormatController(LanguageEngine engine, RulesService rules) {
    this.engine = engine;
    this.rules = rules;
  }

  @PostMapping("/format")
  public FormatResponse format(
      @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody FormatRequest request) {
    String formatted =
        engine.format(request.content(), request.version(), rules.formatConfig(jwt.getSubject()));
    return new FormatResponse(formatted);
  }

  @ExceptionHandler(InvalidSnippetException.class)
  ResponseEntity<FormatErrorResponse> handleInvalidSnippet(InvalidSnippetException e) {
    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
        .body(new FormatErrorResponse(List.of(e.getViolation())));
  }
}
