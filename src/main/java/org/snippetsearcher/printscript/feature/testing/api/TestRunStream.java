package org.snippetsearcher.printscript.feature.testing.api;

import java.io.IOException;
import java.io.UncheckedIOException;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The events of one {@code /tests/run/stream}. The run goes on in its own thread and may still
 * print while the stream is being closed (its timeout can expire at that moment), so everything
 * that touches the emitter goes through one lock and nothing is sent after the last event.
 */
final class TestRunStream {

  private final SseEmitter emitter;
  private boolean closed;

  TestRunStream(SseEmitter emitter) {
    this.emitter = emitter;
  }

  /**
   * An {@code output} event. Once the stream is closed the line is dropped: the run is over for the
   * client.
   *
   * @throws UncheckedIOException if the client is gone
   */
  synchronized void output(String line) {
    if (closed) {
      return;
    }
    send("output", new TestOutputEvent(line));
  }

  /** The last event, and the end of the stream. Nothing is sent after it. */
  synchronized void finish(TestRunResponse result) {
    if (closed) {
      return;
    }
    closed = true;
    try {
      send("finished", result);
      emitter.complete();
    } catch (UncheckedIOException e) {
      emitter.completeWithError(e);
    }
  }

  /** Ends the stream with an error, unless it already ended. */
  synchronized void fail(RuntimeException error) {
    if (closed) {
      return;
    }
    closed = true;
    emitter.completeWithError(error);
  }

  private void send(String event, Object data) {
    try {
      emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
    } catch (IOException e) {
      throw new UncheckedIOException("The client is gone", e);
    }
  }
}
