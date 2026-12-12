package org.snippetsearcher.printscript.core.language;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * {@link LanguageEngine#start}: a run whose user types the inputs as they are asked for (US 10).
 */
class InteractiveRunTest {

  private static final String ASKS_FOR_A_NUMBER =
      "const n: number = readInput(\"N?\");\nprintln(n * 2);\n";

  private final PrintScriptEngine engine = new PrintScriptEngine();

  @Test
  void showsThePromptWaitsForTheInputAndPrintsTheResult() throws InterruptedException {
    Recorder recorder = new Recorder();

    InteractiveRun run = engine.start(ASKS_FOR_A_NUMBER, "1.1", Map.of(), recorder);

    assertThat(recorder.next()).isEqualTo("output:N?");
    assertThat(recorder.next()).isEqualTo("input-requested:N?");
    run.input("4");
    assertThat(recorder.next()).isEqualTo("output:8");
    assertThat(recorder.next()).isEqualTo("finished");
    assertThat(recorder.result().succeeded()).isTrue();
    assertThat(recorder.result().outputs()).containsExactly("N?", "8");
  }

  @Test
  void anInputSentBeforeItIsAskedForWaitsForIt() throws InterruptedException {
    Recorder recorder = new Recorder();
    InteractiveRun run =
        engine.start("println(\"hi\");\n" + ASKS_FOR_A_NUMBER, "1.1", Map.of(), recorder);

    run.input("1");

    assertThat(recorder.awaitResult().outputs()).containsExactly("hi", "N?", "2");
  }

  @Test
  void cancellingWhileWaitingForAnInputStopsTheRun() throws InterruptedException {
    Recorder recorder = new Recorder();
    InteractiveRun run = engine.start(ASKS_FOR_A_NUMBER, "1.1", Map.of(), recorder);
    recorder.skipUntil("input-requested:N?");

    run.cancel();

    assertThat(recorder.next()).isEqualTo("finished");
    assertThat(recorder.result().errors())
        .singleElement()
        .extracting(Violation::rule)
        .isEqualTo(LanguageEngine.CANCELLED);
    run.input("4");
    run.cancel();
    assertThat(recorder.poll()).as("nothing after finished").isNull();
  }

  @Test
  void stopsWhenTheUserTakesTooLongToTypeAnInput() throws InterruptedException {
    PrintScriptEngine impatient =
        new PrintScriptEngine(new ExecutionLimits(null, null, Duration.ofMillis(100)));
    Recorder recorder = new Recorder();

    impatient.start(ASKS_FOR_A_NUMBER, "1.1", Map.of(), recorder);

    ExecutionResult result = recorder.awaitResult();
    assertThat(result.outputs()).containsExactly("N?");
    assertThat(result.errors())
        .singleElement()
        .extracting(Violation::rule)
        .isEqualTo(LanguageEngine.INPUT_TIMEOUT);
  }

  @Test
  void theTimeWaitingForAnInputDoesNotCountForTheTimeout() throws InterruptedException {
    PrintScriptEngine limited =
        new PrintScriptEngine(new ExecutionLimits(Duration.ofMillis(300), null, null));
    Recorder recorder = new Recorder();
    InteractiveRun run = limited.start(ASKS_FOR_A_NUMBER, "1.1", Map.of(), recorder);
    recorder.skipUntil("input-requested:N?");

    Thread.sleep(600);
    run.input("4");

    assertThat(recorder.awaitResult().succeeded()).isTrue();
  }

  @Test
  void stopsPastTheOutputLimit() throws InterruptedException {
    PrintScriptEngine limited = new PrintScriptEngine(new ExecutionLimits(null, 2, null));
    Recorder recorder = new Recorder();

    limited.start("println(1);\nprintln(2);\nprintln(3);\n", "1.1", Map.of(), recorder);

    ExecutionResult result = recorder.awaitResult();
    assertThat(result.outputs()).containsExactly("1", "2");
    assertThat(result.errors())
        .singleElement()
        .extracting(Violation::rule)
        .isEqualTo(LanguageEngine.OUTPUT_LIMIT);
  }

  @Test
  void aSnippetThatDoesNotCompileFinishesWithItsError() throws InterruptedException {
    Recorder recorder = new Recorder();

    engine.start("let x: number = ;\n", "1.1", Map.of(), recorder);

    assertThat(recorder.awaitResult().errors())
        .singleElement()
        .extracting(Violation::rule)
        .isEqualTo(LanguageEngine.SYNTAX_ERROR);
  }

  @Test
  void readEnvSeesOnlyTheGivenVariables() throws InterruptedException {
    Recorder recorder = new Recorder();

    engine.start("println(readEnv(\"GREETING\"));\n", "1.1", Map.of("GREETING", "hello"), recorder);

    assertThat(recorder.awaitResult().outputs()).containsExactly("hello");
  }

  @Test
  void rejectsAnUnknownVersionWithoutStarting() {
    assertThatThrownBy(() -> engine.start("println(1);\n", "9.9", Map.of(), new Recorder()))
        .isInstanceOf(UnsupportedVersionException.class);
  }

  /** Keeps what the run does as {@code output:<line>}, {@code input-requested:<prompt>}... */
  private static class Recorder implements ExecutionListener {

    private final BlockingQueue<String> events = new LinkedBlockingQueue<>();
    private final CopyOnWriteArrayList<ExecutionResult> results = new CopyOnWriteArrayList<>();

    @Override
    public void onOutput(String line) {
      events.add("output:" + line);
    }

    @Override
    public void onInputRequested(String prompt) {
      events.add("input-requested:" + prompt);
    }

    @Override
    public void onFinished(ExecutionResult result) {
      results.add(result);
      events.add("finished");
    }

    String next() throws InterruptedException {
      String event = events.poll(5, TimeUnit.SECONDS);
      assertThat(event).as("an event within 5 s").isNotNull();
      return event;
    }

    String poll() throws InterruptedException {
      return events.poll(200, TimeUnit.MILLISECONDS);
    }

    void skipUntil(String expected) throws InterruptedException {
      String event = next();
      while (!event.equals(expected)) {
        event = next();
      }
    }

    ExecutionResult awaitResult() throws InterruptedException {
      skipUntil("finished");
      return result();
    }

    ExecutionResult result() {
      assertThat(results).hasSize(1);
      return results.get(0);
    }
  }
}
