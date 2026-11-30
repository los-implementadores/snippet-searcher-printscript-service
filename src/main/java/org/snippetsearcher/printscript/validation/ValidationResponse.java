package org.snippetsearcher.printscript.validation;

import java.util.List;
import org.snippetsearcher.printscript.language.Violation;

/**
 * What the snippets service reads ({@code HttpLanguageClient}).
 *
 * @param violations empty if the snippet is valid; otherwise the rule it breaks, with its position
 */
public record ValidationResponse(List<Violation> violations) {}
