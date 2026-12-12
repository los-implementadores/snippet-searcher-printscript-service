package org.snippetsearcher.printscript.feature.language.api;

import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.language.LanguageInfo;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Says which language the service serves, which versions it accepts and which extension its files
 * use (#48). Everything comes from the engine, so a new version of the library changes it without
 * touching the snippets service nor the UI.
 */
@RestController
public class LanguageController {

  private final LanguageEngine engine;

  public LanguageController(LanguageEngine engine) {
    this.engine = engine;
  }

  @GetMapping("/language")
  public LanguageResponse language() {
    LanguageInfo language = engine.language();
    return new LanguageResponse(
        language.name(), language.versions(), language.extension(), language.defaultVersion());
  }
}
