package org.snippetsearcher.printscript.feature.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.StringReader;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.storage.ContentKey;
import org.snippetsearcher.printscript.core.storage.SourceStore;
import org.snippetsearcher.printscript.feature.testing.api.TestRunResponse;
import org.snippetsearcher.printscript.feature.testing.messaging.SnippetNeedsTests;
import org.snippetsearcher.printscript.feature.testing.messaging.SnippetNeedsTests.TestToRun;
import org.snippetsearcher.printscript.feature.testing.messaging.TestsFinished;
import org.snippetsearcher.printscript.messaging.EventPublisher;

class SnippetTestsTest {

  private static final ContentKey KEY = new ContentKey("snippets", "s1");

  private final TestRunner runner = mock(TestRunner.class);
  private final SourceStore sources = mock(SourceStore.class);
  private final EventPublisher events = mock(EventPublisher.class);

  @Test
  void theTestsThatDoNotFitInTheBudgetFailWithTimeoutWithoutRunning() throws Exception {
    when(sources.open(KEY)).thenAnswer(invocation -> new StringReader("println(1);"));
    when(runner.run(eq("println(1);"), eq("1.1"), anyList(), anyList(), anyMap()))
        .thenAnswer(
            invocation -> {
              Thread.sleep(80);
              return TestRunResponse.success(List.of("1"));
            });
    SnippetTests tests = new SnippetTests(runner, sources, events, Duration.ofMillis(40));

    tests.runAll(needsTests("t1", "t2", "t3"));

    verify(runner, times(1)).run(anyString(), anyString(), anyList(), anyList(), anyMap());
    List<TestsFinished.TestResult> results = published().results();
    assertThat(results)
        .extracting(TestsFinished.TestResult::testId)
        .containsExactly("t1", "t2", "t3");
    assertThat(results.get(0).result()).isEqualTo(TestRunResponse.Result.SUCCESS);
    for (TestsFinished.TestResult late : results.subList(1, 3)) {
      assertThat(late.result()).isEqualTo(TestRunResponse.Result.FAIL);
      assertThat(late.error()).startsWith(LanguageEngine.TIMEOUT + ":");
      assertThat(late.outputs()).isEmpty();
    }
  }

  @Test
  void everyTestRunsWhileTheBudgetLasts() {
    when(sources.open(KEY)).thenAnswer(invocation -> new StringReader("println(1);"));
    when(runner.run(anyString(), anyString(), anyList(), anyList(), anyMap()))
        .thenReturn(TestRunResponse.success(List.of("1")));
    SnippetTests tests = new SnippetTests(runner, sources, events, Duration.ofMinutes(1));

    tests.runAll(needsTests("t1", "t2"));

    verify(runner, times(2)).run(anyString(), anyString(), anyList(), anyList(), anyMap());
    assertThat(published().results()).hasSize(2);
  }

  @Test
  void theBudgetMustBePositive() {
    assertThatThrownBy(() -> new SnippetTests(runner, sources, events, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private TestsFinished published() {
    ArgumentCaptor<TestsFinished> captor = ArgumentCaptor.forClass(TestsFinished.class);
    verify(events).publish(eq(TestsFinished.TYPE), captor.capture());
    return captor.getValue();
  }

  private static SnippetNeedsTests needsTests(String... ids) {
    return new SnippetNeedsTests(
        "s1",
        "owner",
        "printscript",
        "1.1",
        KEY,
        1L,
        java.util.Arrays.stream(ids)
            .map(id -> new TestToRun(id, List.of(), List.of("1")))
            .toList());
  }
}
