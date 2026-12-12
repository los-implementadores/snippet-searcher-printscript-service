package org.snippetsearcher.printscript.feature.testing;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snippetsearcher.printscript.core.language.UnsupportedVersionException;
import org.snippetsearcher.printscript.core.storage.ContentKey;
import org.snippetsearcher.printscript.core.storage.SourceNotFoundException;
import org.snippetsearcher.printscript.core.storage.SourceStore;
import org.snippetsearcher.printscript.feature.testing.messaging.SnippetNeedsTests;
import org.snippetsearcher.printscript.feature.testing.messaging.TestsFinished;
import org.snippetsearcher.printscript.messaging.EventPublisher;
import org.snippetsearcher.printscript.messaging.UnprocessableMessageException;
import org.springframework.stereotype.Service;

/**
 * Runs every test of a snippet when it or its tests change (US 16) and publishes the results as
 * {@code tests-finished}, with the same runner and limits as {@code POST /tests/run}.
 *
 * <p>The code is downloaded whole from the asset service <em>before</em> running anything, so a
 * slow asset service never counts against the execution timeout of a test. A test that fails is a
 * result, not an error. A snippet whose code is gone (deleted after the event) is skipped. If the
 * asset service fails, even halfway through the body, the exception reaches the consumer and the
 * message is retried. An unknown version, or code over {@link #MAX_SOURCE_CHARS}, can't be fixed by
 * retrying: the message goes to the dead letter stream.
 */
@Service
public class SnippetTests {

  /** Larger code is not run: it would only be held in memory to time out. */
  public static final int MAX_SOURCE_CHARS = 1_000_000;

  private static final Logger LOGGER = LoggerFactory.getLogger(SnippetTests.class);

  private final TestRunner runner;
  private final SourceStore sources;
  private final EventPublisher events;

  public SnippetTests(TestRunner runner, SourceStore sources, EventPublisher events) {
    this.runner = runner;
    this.sources = sources;
    this.events = events;
  }

  /** Runs inside the dispatcher's transaction, so the result is published only if it commits. */
  public void runAll(SnippetNeedsTests request) {
    String content;
    try {
      content = download(request.snippetId(), request.contentKey());
    } catch (SourceNotFoundException e) {
      LOGGER.warn(
          "snippet skipped, its code is gone: snippetId={} revision={} ({})",
          request.snippetId(),
          request.revision(),
          e.getMessage());
      return;
    }
    List<TestsFinished.TestResult> results;
    try {
      results =
          request.tests().stream()
              .map(
                  test ->
                      TestsFinished.TestResult.of(
                          test.testId(),
                          runner.run(
                              content,
                              request.version(),
                              test.inputs(),
                              test.expectedOutputs(),
                              Map.of())))
              .toList();
    } catch (UnsupportedVersionException e) {
      throw new UnprocessableMessageException(
          "Cannot run the tests of snippet " + request.snippetId() + ": " + e.getMessage(), e);
    }
    events.publish(
        TestsFinished.TYPE, new TestsFinished(request.snippetId(), request.revision(), results));
    LOGGER.info(
        "snippet tested, snippetId={} revision={} tests={} failed={}",
        request.snippetId(),
        request.revision(),
        results.size(),
        results.stream().filter(result -> result.error() != null).count());
  }

  private String download(String snippetId, ContentKey key) {
    try (Reader source = sources.open(key)) {
      StringBuilder code = new StringBuilder();
      char[] buffer = new char[8192];
      for (int read = source.read(buffer); read >= 0; read = source.read(buffer)) {
        code.append(buffer, 0, read);
        if (code.length() > MAX_SOURCE_CHARS) {
          throw new UnprocessableMessageException(
              "The code of snippet "
                  + snippetId
                  + " is longer than "
                  + MAX_SOURCE_CHARS
                  + " characters");
        }
      }
      return code.toString();
    } catch (IOException e) {
      throw new UncheckedIOException("Could not read the code of snippet " + snippetId, e);
    }
  }
}
