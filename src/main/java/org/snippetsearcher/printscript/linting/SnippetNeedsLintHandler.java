package org.snippetsearcher.printscript.linting;

import org.snippetsearcher.printscript.events.MessageHandler;
import org.springframework.stereotype.Component;

/** Lints a snippet again when snippets asks for it, and answers with the {@code revision} sent. */
@Component
class SnippetNeedsLintHandler implements MessageHandler<SnippetNeedsLint> {

  static final String TYPE = "snippet-needs-lint";

  private final SnippetLinter linter;

  SnippetNeedsLintHandler(SnippetLinter linter) {
    this.linter = linter;
  }

  @Override
  public String type() {
    return TYPE;
  }

  @Override
  public Class<SnippetNeedsLint> payloadType() {
    return SnippetNeedsLint.class;
  }

  @Override
  public void handle(SnippetNeedsLint payload) {
    linter.lint(
        payload.snippetId(),
        payload.ownerId(),
        payload.version(),
        payload.contentKey(),
        payload.content(),
        payload.revision());
  }
}
