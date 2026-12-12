package org.snippetsearcher.printscript.feature.testing.messaging;

import org.snippetsearcher.printscript.feature.testing.SnippetTests;
import org.snippetsearcher.printscript.messaging.MessageHandler;
import org.springframework.stereotype.Component;

/** Runs every test of a snippet when snippets asks for it, and answers with the revision sent. */
@Component
class SnippetNeedsTestsHandler implements MessageHandler<SnippetNeedsTests> {

  static final String TYPE = "snippet-needs-tests";

  private final SnippetTests tests;

  SnippetNeedsTestsHandler(SnippetTests tests) {
    this.tests = tests;
  }

  @Override
  public String type() {
    return TYPE;
  }

  @Override
  public Class<SnippetNeedsTests> payloadType() {
    return SnippetNeedsTests.class;
  }

  @Override
  public void handle(SnippetNeedsTests payload) {
    tests.runAll(payload);
  }
}
