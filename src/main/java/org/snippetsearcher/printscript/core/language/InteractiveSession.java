package org.snippetsearcher.printscript.core.language;

import static org.snippetsearcher.printscript.core.language.LanguageEngine.CANCELLED;
import static org.snippetsearcher.printscript.core.language.LanguageEngine.INPUT_TIMEOUT;
import static org.snippetsearcher.printscript.core.language.LanguageEngine.OUTPUT_LIMIT;
import static org.snippetsearcher.printscript.core.language.LanguageEngine.TIMEOUT;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * The state of one {@link InteractiveRun}, with nothing of PrintScript: {@link PrintScriptEngine}
 * plugs {@link #print} and {@link #readInput} into the interpreter.
 *
 * <p>Limits: {@link ExecutionLimits#timeout()} counts only the time the snippet runs, not the time
 * it waits for its user, who has {@link ExecutionLimits#inputTimeout()} for each input. {@link
 * ExecutionLimits#maxOutputs()} is the same as in a run with the inputs given up front.
 *
 * <p>Two locks: {@code this} guards the state and is held only briefly, and {@code emitting} is
 * held while the listener is called, so its calls come one at a time and in order (nothing after
 * {@code onFinished}). {@link #supervise()} only needs {@code this}, so a slow listener (a client
 * that reads slowly) does not hold it up. Always {@code emitting} first, then {@code this}.
 *
 * <p>Whatever stops the run (a limit, {@link #cancel()}) finishes it at once, without waiting for
 * the snippet's thread: that thread is interrupted and abandoned, and its next {@code println} or
 * {@code readInput} ends it, as in {@link PrintScriptEngine#run}.
 */
final class InteractiveSession implements InteractiveRun {

  /** Put in the queue to wake a {@link #readInput} when the run stops. */
  private static final Object STOP = new Object();

  /** How often {@link #supervise()} looks again while the snippet waits for an input. */
  private static final long IDLE_CHECK_NANOS = TimeUnit.MILLISECONDS.toNanos(100);

  private final ExecutionLimits limits;
  private final ExecutionListener listener;
  private final Object emitting = new Object();
  private final BlockingQueue<Object> inputs = new LinkedBlockingQueue<>();
  private final List<String> outputs = new ArrayList<>();
  private final CountDownLatch done = new CountDownLatch(1);
  private final long startedAt = System.nanoTime();

  /** Guarded by {@code this}. */
  private boolean finished;

  /** Guarded by {@code this}. */
  private boolean waiting;

  /** Guarded by {@code this}. */
  private long waitingSince;

  /** Guarded by {@code this}. */
  private long waited;

  /** Guarded by {@code this}. */
  private Future<?> execution;

  InteractiveSession(ExecutionLimits limits, ExecutionListener listener) {
    this.limits = limits;
    this.listener = listener;
  }

  /** The thread running the snippet, to interrupt it when the run stops. */
  synchronized void attach(Future<?> execution) {
    this.execution = execution;
    if (finished) {
      execution.cancel(true);
    }
  }

  @Override
  public void input(String value) {
    if (!isFinished()) {
      inputs.add(value);
    }
  }

  @Override
  public void cancel() {
    stop(new Violation(CANCELLED, "The run was cancelled", 0, 0));
  }

  /** {@code println}: past {@link ExecutionLimits#maxOutputs()} the run stops. */
  void print(String line) {
    synchronized (emitting) {
      boolean fits;
      synchronized (this) {
        if (finished) {
          throw new Stopped();
        }
        fits = outputs.size() < limits.maxOutputs();
        if (fits) {
          outputs.add(line);
        }
      }
      if (fits) {
        listener.onOutput(line);
        return;
      }
    }
    stop(
        new Violation(
            OUTPUT_LIMIT, "The snippet printed more than " + limits.maxOutputs() + " lines", 0, 0));
    throw new Stopped();
  }

  /** {@code readInput}: blocks until {@link #input} or {@link ExecutionLimits#inputTimeout()}. */
  String readInput(String prompt) {
    synchronized (emitting) {
      synchronized (this) {
        if (finished) {
          throw new Stopped();
        }
        waiting = true;
        waitingSince = System.nanoTime();
      }
      listener.onInputRequested(prompt);
    }
    Object value;
    try {
      value = inputs.poll(limits.inputTimeout().toNanos(), TimeUnit.NANOSECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new Stopped();
    } finally {
      synchronized (this) {
        waited += System.nanoTime() - waitingSince;
        waiting = false;
      }
    }
    if (value == null) {
      stop(
          new Violation(
              INPUT_TIMEOUT, "No input in " + limits.inputTimeout().toSeconds() + " s", 0, 0));
      throw new Stopped();
    }
    if (value == STOP) {
      throw new Stopped();
    }
    return (String) value;
  }

  /** The snippet ran to the end, or stopped at an error of its own. */
  void complete(List<Violation> errors) {
    finish(errors);
  }

  /**
   * Stops the run when it has run for longer than {@link ExecutionLimits#timeout()}, not counting
   * the time it waited for inputs. Returns when the run finishes, for whatever reason.
   */
  void supervise() {
    long budget = limits.timeout().toNanos();
    try {
      while (true) {
        long left = budget - runningNanos();
        boolean waiting = isWaiting();
        if (left <= 0 && !waiting) {
          stop(
              new Violation(
                  TIMEOUT,
                  "The snippet took longer than " + limits.timeout().toMillis() + " ms",
                  0,
                  0));
          return;
        }
        long pause = waiting ? Math.max(left, IDLE_CHECK_NANOS) : left;
        if (done.await(pause, TimeUnit.NANOSECONDS)) {
          return;
        }
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private void stop(Violation reason) {
    if (finish(List.of(reason))) {
      inputs.add(STOP);
      Future<?> running;
      synchronized (this) {
        running = execution;
      }
      if (running != null) {
        running.cancel(true);
      }
    }
  }

  /** Tells the listener, once. Returns whether this call was the one that finished the run. */
  private boolean finish(List<Violation> errors) {
    synchronized (emitting) {
      ExecutionResult result;
      synchronized (this) {
        if (finished) {
          return false;
        }
        finished = true;
        result = new ExecutionResult(outputs, errors);
      }
      done.countDown();
      listener.onFinished(result);
      return true;
    }
  }

  private synchronized boolean isFinished() {
    return finished;
  }

  private synchronized boolean isWaiting() {
    return waiting;
  }

  private synchronized long runningNanos() {
    long now = System.nanoTime();
    long waitingNow = waiting ? now - waitingSince : 0;
    return now - startedAt - waited - waitingNow;
  }

  /**
   * Thrown from {@link #print} or {@link #readInput} to unwind the snippet's thread once the run
   * has finished. The run already told its listener why.
   */
  static final class Stopped extends RuntimeException {

    private static final long serialVersionUID = 1L;

    Stopped() {
      super("The run already finished", null, false, false);
    }
  }
}
