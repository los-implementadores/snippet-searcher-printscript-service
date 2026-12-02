package org.snippetsearcher.printscript.feature.parserrelease;

/**
 * {@code parser-released} to {@code printscript.out}: this service now runs a new version of the
 * language's engine, so results for the same snippet may change. snippets answers with a {@code
 * snippet-needs-lint} for every snippet of that language.
 *
 * @param language the language whose engine changed ({@code printscript})
 * @param version the engine version, e.g. {@code 2.0.0} (not a language version like {@code 1.1})
 */
public record ParserReleased(String language, String version) {

  public static final String TYPE = "parser-released";
}
