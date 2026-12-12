package org.snippetsearcher.printscript.feature.testing;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.language.UnsupportedVersionException;
import org.snippetsearcher.printscript.core.storage.ContentKey;
import org.snippetsearcher.printscript.core.storage.SourceNotFoundException;
import org.snippetsearcher.printscript.core.storage.SourceStore;
import org.snippetsearcher.printscript.feature.testing.api.TestRunResponse;
import org.snippetsearcher.printscript.feature.testing.messaging.SnippetNeedsTests;
import org.snippetsearcher.printscript.feature.testing.messaging.TestsFinished;
import org.snippetsearcher.printscript.messaging.EventPublisher;
import org.snippetsearcher.printscript.messaging.UnprocessableMessageException;
import org.springframework.beans.factory.annotation.Value;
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
 *
 * <p>The tests run one after another on the thread of the consumer and the outbox relay, so the
 * whole snippet has a time budget: a test that has not started when it runs out is not run and
 * fails with {@link LanguageEngine#TIMEOUT}. A snippet can then take at most the budget plus the
 * timeout of the test that was running.
 */
@Service
public class SnippetTests {

  /** Larger code is not run: it would only be held in memory to time out. */
  public static final int MAX_SOURCE_CHARS = 1_000_000;

  private static final Logger LOGGER = LoggerFactory.getLogger(SnippetTests.class);

  private final TestRunner runner;
  private final SourceStore sources;
  private final EventPublisher events;
  private final Duration budget;

  /**
   * @param budget the most time all the tests of a snippet may take to start ({@code
   *     execution.tests-budget}, {@code EXECUTION_TESTS_BUDGET})
   */
  public SnippetTests(
      TestRunner runner,
      SourceStore sources,
      EventPublisher events,
      @Value("${execution.tests-budget:30s}") Duration budget) {
    if (budget.isNegative() || budget.isZero()) {
      throw new IllegalArgumentException("execution.tests-budget must be positive");
    }
    this.runner = runner;
    this.sources = sources;
    this.events = events;
    this.budget = budget;
  }

  /** Runs inside the dispatcher's transaction, so the result is published only if it commits. */
  public void runAll(SnippetNeedsTests request) {
    if (request.tests().isEmpty()) {
      LOGGER.info(
          "snippet without tests, nothing to run: snippetId={} revision={}",
          request.snippetId(),
          request.revision());
      return;
    }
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
    List<TestsFinished.TestResult> results = runTests(request, content);
    events.publish(
        TestsFinished.TYPE, new TestsFinished(request.snippetId(), request.revision(), results));
    LOGGER.info(
        "snippet tested, snippetId={} revision={} tests={} failed={}",
        request.snippetId(),
        request.revision(),
        results.size(),
        results.stream().filter(result -> result.error() != null).count());
  }

  private List<TestsFinished.TestResult> runTests(SnippetNeedsTests request, String content) {
    long deadline = System.nanoTime() + budget.toNanos();
    List<TestsFinished.TestResult> results = new ArrayList<>();
    for (SnippetNeedsTests.TestToRun test : request.tests()) {
      if (System.nanoTime() - deadline >= 0) {
        results.add(
            TestsFinished.TestResult.of(
                test.testId(),
                TestRunResponse.fail(
                    List.of(),
                    LanguageEngine.TIMEOUT
                        + ": the tests of the snippet went past "
                        + budget.toMillis()
                        + " ms")));
        continue;
      }
      try {
        results.add(
            TestsFinished.TestResult.of(
                test.testId(),
                runner.run(
                    content, request.version(), test.inputs(), test.expectedOutputs(), Map.of())));
      } catch (UnsupportedVersionException e) {
        throw new UnprocessableMessageException(
            "Cannot run the tests of snippet " + request.snippetId() + ": " + e.getMessage(), e);
      }
    }
    return results;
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
