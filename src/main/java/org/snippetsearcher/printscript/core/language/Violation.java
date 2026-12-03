package org.snippetsearcher.printscript.core.language;

/**
 * A problem found in a snippet: a lint rule it breaks, or the error that stops it from compiling or
 * running.
 *
 * @param rule the lint rule key, or {@link LanguageEngine#SYNTAX_ERROR}, {@link
 *     LanguageEngine#SEMANTIC_ERROR} or {@link LanguageEngine#RUNTIME_ERROR}
 * @param line 1-based; 0 when the language does not say where
 * @param column 1-based; 0 when the language does not say where
 */
public record Violation(String rule, String message, int line, int column) {}
