package org.snippetsearcher.printscript.feature.testing.api;

import jakarta.annotation.PreDestroy;
import jakarta.validation.Valid;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.snippetsearcher.printscript.core.language.ExecutionLimits;
import org.snippetsearcher.printscript.feature.testing.TestRunner;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Runs one test case of a snippet (US 8 and US 9). The snippets service owns the tests; this
 * endpoint only runs them and does not store anything.
 *
 * <p>A test that fails is not an error of the request: it answers 200 with {@code "fail"}. A
 * malformed request (no {@code content}, an unknown version) answers 400.
 */
@RestController
public class TestRunController {

  /** On top of the run's own timeout, for the last events to get out. */
  private static final Duration STREAM_MARGIN = Duration.ofSeconds(5);

  private final TestRunner runner;

  private final Duration streamTimeout;

  /** The run blocks its thread until it ends, so each stream gets its own (virtual) one. */
  private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

  public TestRunController(TestRunner runner, ExecutionLimits limits) {
    this.runner = runner;
    this.streamTimeout = limits.timeout().plus(STREAM_MARGIN);
  }

  @PostMapping("/tests/run")
  public TestRunResponse run(@Valid @RequestBody TestRunRequest request) {
    return runner.run(request);
  }

  /**
   * Same as {@code /tests/run}, but as Server-Sent Events (US 9): an {@code output} event with
   * {@code {line}} each time the snippet prints, and a last {@code finished} event with the same
   * body {@code /tests/run} answers. Errors in the request still answer 400 before the stream
   * starts. If the client leaves, the run stops at its next {@code println}.
   */
  @PostMapping(value = "/tests/run/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter stream(@Valid @RequestBody TestRunRequest request) {
    runner.requireVersion(request.version());
    SseEmitter emitter = new SseEmitter(streamTimeout.toMillis());
    executor.execute(() -> runAndSend(request, emitter));
    return emitter;
  }

  @PreDestroy
  void shutdown() {
    executor.shutdownNow();
  }

  private void runAndSend(TestRunRequest request, SseEmitter emitter) {
    try {
      TestRunResponse result =
          runner.run(request, line -> send(emitter, "output", new TestOutputEvent(line)));
      send(emitter, "finished", result);
      emitter.complete();
    } catch (RuntimeException e) {
      emitter.completeWithError(e);
    }
  }

  private static void send(SseEmitter emitter, String event, Object data) {
    try {
      emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
    } catch (IOException e) {
      throw new UncheckedIOException("The client is gone", e);
    }
  }
}
