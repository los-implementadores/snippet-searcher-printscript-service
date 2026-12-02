package org.snippetsearcher.printscript.feature.formatting.messaging;

import org.snippetsearcher.printscript.feature.formatting.SnippetFormatter;
import org.snippetsearcher.printscript.messaging.MessageHandler;
import org.springframework.stereotype.Component;

/**
 * Formats a snippet again when snippets asks for it, and answers with the {@code revision} sent.
 */
@Component
class SnippetNeedsFormatHandler implements MessageHandler<SnippetNeedsFormat> {

  static final String TYPE = "snippet-needs-format";

  private final SnippetFormatter formatter;

  SnippetNeedsFormatHandler(SnippetFormatter formatter) {
    this.formatter = formatter;
  }

  @Override
  public String type() {
    return TYPE;
  }

  @Override
  public Class<SnippetNeedsFormat> payloadType() {
    return SnippetNeedsFormat.class;
  }

  @Override
  public void handle(SnippetNeedsFormat payload) {
    formatter.format(
        new SnippetFormatter.Request(
            payload.snippetId(),
            payload.ownerId(),
            payload.version(),
            payload.contentKey(),
            payload.content(),
            payload.formattedKey(),
            payload.revision()));
  }
}
