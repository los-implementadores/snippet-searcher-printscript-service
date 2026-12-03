package org.snippetsearcher.printscript.feature.formatting.api;

import java.util.List;
import org.snippetsearcher.printscript.core.language.Violation;

/**
 * Why a snippet could not be formatted, in the same shape {@code POST /validate} answers.
 *
 * @param violations the error that stops the snippet from compiling, and only that one
 */
public record FormatErrorResponse(List<Violation> violations) {}
