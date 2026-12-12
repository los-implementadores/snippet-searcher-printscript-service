package org.snippetsearcher.printscript.feature.testing.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class TestRunStreamTest {

  private static final TestRunResponse RESULT = TestRunResponse.success(List.of("a"));

  @Test
  void sendsTheOutputsAndThenFinishes() {
    RecordingEmitter emitter = new RecordingEmitter();
    TestRunStream stream = new TestRunStream(emitter);

    stream.output("a");
    stream.finish(RESULT);

    assertThat(emitter.events).containsExactly("send", "send", "complete");
    assertThat(emitter.completed).isTrue();
  }

  @Test
  void dropsTheOutputsThatComeAfterTheFinish() {
    RecordingEmitter emitter = new RecordingEmitter();
    TestRunStream stream = new TestRunStream(emitter);

    stream.finish(RESULT);
    stream.output("late");
    stream.finish(RESULT);
    stream.fail(new IllegalStateException("late"));

    assertThat(emitter.events).containsExactly("send", "complete");
    assertThat(emitter.error).isNull();
  }

  @Test
  void aRunThatPrintsWhileTheStreamFinishesSendsNothingAfterTheFinish() throws Exception {
    BlockingEmitter emitter = new BlockingEmitter();
    TestRunStream stream = new TestRunStream(emitter);

    Thread printing = Thread.ofVirtual().start(() -> stream.output("a"));
    assertThat(emitter.inSend.await(5, TimeUnit.SECONDS)).isTrue();
    Thread finishing = Thread.ofVirtual().start(() -> stream.finish(RESULT));
    emitter.release.countDown();
    printing.join();
    finishing.join();

    assertThat(emitter.events).containsExactly("send", "send", "complete");
  }

  @Test
  void aClientThatLeftFailsTheOutputAndTheStreamEndsWithTheError() {
    RecordingEmitter emitter = new RecordingEmitter();
    emitter.failSends = true;
    TestRunStream stream = new TestRunStream(emitter);

    assertThatThrownBy(() -> stream.output("a")).isInstanceOf(UncheckedIOException.class);
    stream.finish(RESULT);

    assertThat(emitter.error).isInstanceOf(UncheckedIOException.class);
  }

  @Test
  void failEndsTheStreamWithTheError() {
    RecordingEmitter emitter = new RecordingEmitter();
    TestRunStream stream = new TestRunStream(emitter);
    IllegalStateException error = new IllegalStateException("boom");

    stream.fail(error);
    stream.output("late");

    assertThat(emitter.error).isSameAs(error);
    assertThat(emitter.events).isEmpty();
  }

  private static class RecordingEmitter extends SseEmitter {

    final List<String> events = new ArrayList<>();
    boolean completed;
    Throwable error;
    boolean failSends;

    @Override
    public synchronized void send(SseEventBuilder builder) throws IOException {
      if (failSends) {
        throw new IOException("broken pipe");
      }
      events.add("send");
    }

    @Override
    public synchronized void complete() {
      completed = true;
      events.add("complete");
    }

    @Override
    public synchronized void completeWithError(Throwable ex) {
      error = ex;
    }
  }

  /** The first send waits, to leave time for a finish to arrive in the meantime. */
  private static final class BlockingEmitter extends RecordingEmitter {

    final CountDownLatch inSend = new CountDownLatch(1);
    final CountDownLatch release = new CountDownLatch(1);

    @Override
    public void send(SseEventBuilder builder) throws IOException {
      if (inSend.getCount() > 0) {
        inSend.countDown();
        try {
          release.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
      }
      super.send(builder);
    }
  }
}
