package org.snippetsearcher.printscript.core.rules;

/**
 * {@code lint-rules-changed} or {@code format-rules-changed} to {@code printscript.out}: the
 * owner's effective rules of that kind changed. snippets answers with a {@code snippet-needs-lint}
 * or {@code snippet-needs-format} for each snippet of the owner in that language.
 *
 * @param ownerId the user whose rules changed (the {@code sub} of their token)
 * @param language the language the rules belong to ({@code printscript})
 */
public record RulesChanged(String ownerId, String language) {

  public static final String LINT_TYPE = "lint-rules-changed";
  public static final String FORMAT_TYPE = "format-rules-changed";

  static String typeOf(RuleKind kind) {
    return kind == RuleKind.LINT ? LINT_TYPE : FORMAT_TYPE;
  }
}
