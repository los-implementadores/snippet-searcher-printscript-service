package org.snippetsearcher.printscript.feature.formatting.messaging;

import org.snippetsearcher.printscript.feature.formatting.SnippetFormatter;
import org.snippetsearcher.printscript.messaging.MessageHandler;
import org.springframework.stereotype.Component;

/**
 * Formats a snippet when it is saved, and answers with its {@code formatRevision}. Linting handles
 * the same event on its own.
 */
@Component
class SnippetSavedFormatHandler implements MessageHandler<SnippetSaved> {

  static final String TYPE = "snippet-saved";

  private final SnippetFormatter formatter;

  SnippetSavedFormatHandler(SnippetFormatter formatter) {
    this.formatter = formatter;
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
    formatter.format(
        new SnippetFormatter.Request(
            payload.snippetId(),
            payload.ownerId(),
            payload.version(),
            payload.contentKey(),
            payload.content(),
            payload.formattedKey(),
            payload.formatRevision()));
  }
}
