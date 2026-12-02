package org.snippetsearcher.printscript.feature.linting.messaging;

import org.snippetsearcher.printscript.feature.linting.SnippetLinter;
import org.snippetsearcher.printscript.messaging.MessageHandler;
import org.springframework.stereotype.Component;

/** Lints a snippet when it is saved, and answers with its {@code lintRevision}. */
@Component
class SnippetSavedHandler implements MessageHandler<SnippetSaved> {

  static final String TYPE = "snippet-saved";

  private final SnippetLinter linter;

  SnippetSavedHandler(SnippetLinter linter) {
    this.linter = linter;
  }

  @Override
  public String type() {
    return TYPE;
  }

  @Override
  public Class<SnippetSaved> payloadType() {
    return SnippetSaved.class;
  }

  @Override
  public void handle(SnippetSaved payload) {
    linter.lint(
        payload.snippetId(),
        payload.ownerId(),
        payload.version(),
        payload.contentKey(),
        payload.content(),
        payload.lintRevision());
  }
}
