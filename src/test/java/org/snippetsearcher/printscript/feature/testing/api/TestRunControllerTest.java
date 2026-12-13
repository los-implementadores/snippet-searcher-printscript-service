package org.snippetsearcher.printscript.feature.testing.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.printscript.core.language.ExecutionResult;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.language.UnsupportedVersionException;
import org.snippetsearcher.printscript.core.language.Violation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TestRunControllerTest {

  private static final String SNIPPET = "println(readInput(\"x\"));";

  private static final String BODY =
      """
      {"content": "println(readInput(\\"x\\"));", "version": "1.1",
       "inputs": ["a"], "expectedOutputs": ["x", "a"]}
      """;

  @Autowired private MockMvc mvc;

  @MockitoBean private LanguageEngine engine;

  @Test
  void succeedsWhenTheOutputsMatch() throws Exception {
    when(engine.run(SNIPPET, "1.1", List.of("a"), Map.of()))
        .thenReturn(new ExecutionResult(List.of("x", "a"), List.of()));

    mvc.perform(run(BODY))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.result").value("success"))
        .andExpect(jsonPath("$.outputs.length()").value(2))
        .andExpect(jsonPath("$.error").doesNotExist());
  }

  @Test
  void failsWhenAnOutputIsDifferent() throws Exception {
    when(engine.run(SNIPPET, "1.1", List.of("a"), Map.of()))
        .thenReturn(new ExecutionResult(List.of("x", "b"), List.of()));

    mvc.perform(run(BODY))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value("fail"))
        .andExpect(jsonPath("$.outputs[1]").value("b"))
        .andExpect(jsonPath("$.error").value("Output 2: expected \"a\" but got \"b\""));
  }

  @Test
  void failsWhenItPrintsLessThanExpected() throws Exception {
    when(engine.run(SNIPPET, "1.1", List.of("a"), Map.of()))
        .thenReturn(new ExecutionResult(List.of("x"), List.of()));

    mvc.perform(run(BODY))
        .andExpect(jsonPath("$.result").value("fail"))
        .andExpect(jsonPath("$.error").value("Expected 2 outputs but got 1"));
  }

  @Test
  void failsWhenInputsAreMissing() throws Exception {
    when(engine.run(SNIPPET, "1.1", List.of(), Map.of()))
        .thenReturn(
            new ExecutionResult(
                List.of("x"),
                List.of(
                    new Violation(LanguageEngine.RUNTIME_ERROR, "End of input reached", 1, 9))));

    mvc.perform(
            run(
                """
                {"content": "println(readInput(\\"x\\"));", "version": "1.1",
                 "expectedOutputs": ["x", "a"]}
                """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value("fail"))
        .andExpect(jsonPath("$.outputs[0]").value("x"))
        .andExpect(jsonPath("$.error").value("runtime-error: End of input reached"));
  }

  @Test
  void failsOnAnExecutionErrorEvenIfTheOutputsMatch() throws Exception {
    when(engine.run(SNIPPET, "1.1", List.of("a"), Map.of()))
        .thenReturn(
            new ExecutionResult(
                List.of("x", "a"),
                List.of(new Violation(LanguageEngine.RUNTIME_ERROR, "Division by zero", 2, 1))));

    mvc.perform(run(BODY))
        .andExpect(jsonPath("$.result").value("fail"))
        .andExpect(jsonPath("$.error").value("runtime-error: Division by zero"));
  }

  @Test
  void failsWhenItGoesPastALimit() throws Exception {
    when(engine.run(SNIPPET, "1.1", List.of("a"), Map.of()))
        .thenReturn(
            new ExecutionResult(
                List.of("x"),
                List.of(
                    new Violation(
                        LanguageEngine.TIMEOUT, "The snippet took longer than 5000 ms", 0, 0))));

    mvc.perform(run(BODY))
        .andExpect(jsonPath("$.result").value("fail"))
        .andExpect(jsonPath("$.error").value("timeout: The snippet took longer than 5000 ms"));
  }

  @Test
  void passesOnlyTheRequestEnvironment() throws Exception {
    when(engine.run("println(readEnv(\"A\"));", "1.1", List.of(), Map.of("A", "1")))
        .thenReturn(new ExecutionResult(List.of("1"), List.of()));

    mvc.perform(
            run(
                """
                {"content": "println(readEnv(\\"A\\"));", "version": "1.1",
                 "expectedOutputs": ["1"], "env": {"A": "1"}}
                """))
        .andExpect(jsonPath("$.result").value("success"));
  }

  @Test
  void anUnknownVersionIsABadRequest() throws Exception {
    when(engine.run(anyString(), any(), anyList(), anyMap()))
        .thenThrow(new UnsupportedVersionException("Unknown PrintScript version: 9.9"));

    mvc.perform(run("{\"content\": \"println(1);\", \"version\": \"9.9\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.detail").value("Unknown PrintScript version: 9.9"));
  }

  @Test
  void aRequestWithoutContentIsABadRequest() throws Exception {
    mvc.perform(run("{\"version\": \"1.0\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));

    verify(engine, never()).run(any(), any(), any(), any());
  }

  @Test
  void aRequestWithoutVersionIsABadRequest() throws Exception {
    mvc.perform(run("{\"content\": \"println(1);\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));

    verify(engine, never()).run(any(), any(), any(), any());
  }

  @Test
  void aNullInputIsABadRequest() throws Exception {
    mvc.perform(run("{\"content\": \"println(1);\", \"version\": \"1.0\", \"inputs\": [null]}"))
        .andExpect(status().isBadRequest());

    verify(engine, never()).run(any(), any(), any(), any());
  }

  @Test
  void expectedOutputsMustBeAList() throws Exception {
    mvc.perform(run("{\"content\": \"println(1);\", \"version\": \"1.0\", \"expectedOutputs\": 1}"))
        .andExpect(status().isBadRequest());

    verify(engine, never()).run(any(), any(), any(), any());
  }

  @Test
  void needsAToken() throws Exception {
    mvc.perform(post("/tests/run").contentType(MediaType.APPLICATION_JSON).content(BODY))
        .andExpect(status().isUnauthorized());

    verify(engine, never()).run(any(), any(), any(), any());
  }

  @Test
  void streamsTheOutputsAsTheSnippetPrintsThem() throws Exception {
    when(engine.run(eq(SNIPPET), eq("1.1"), eq(List.of("a")), eq(Map.of()), any()))
        .thenAnswer(
            invocation -> {
              Consumer<String> onOutput = invocation.getArgument(4);
              onOutput.accept("x");
              onOutput.accept("b");
              return new ExecutionResult(List.of("x", "b"), List.of());
            });

    MvcResult started = mvc.perform(stream(BODY)).andExpect(request().asyncStarted()).andReturn();
    started.getAsyncResult(5_000);

    assertThat(started.getResponse().getContentType()).startsWith("text/event-stream");
    assertThat(started.getResponse().getContentAsString())
        .containsSubsequence(
            "event:output",
            "{\"line\":\"x\"}",
            "event:output",
            "{\"line\":\"b\"}",
            "event:finished",
            "\"result\":\"fail\"",
            "Output 2: expected \\\"a\\\" but got \\\"b\\\"");
  }

  @Test
  void anUnknownVersionIsABadRequestBeforeStreaming() throws Exception {
    doThrow(new UnsupportedVersionException("Unknown PrintScript version: 9.9"))
        .when(engine)
        .requireVersion("9.9");

    mvc.perform(stream("{\"content\": \"println(1);\", \"version\": \"9.9\"}"))
        .andExpect(request().asyncNotStarted())
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("Unknown PrintScript version: 9.9"));
  }

  @Test
  void streamingNeedsAToken() throws Exception {
    mvc.perform(
            post("/tests/run/stream")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content(BODY))
        .andExpect(status().isUnauthorized());

    verify(engine, never()).run(any(), any(), any(), any(), any());
  }

  private static MockHttpServletRequestBuilder stream(String body) {
    return post("/tests/run/stream")
        .with(jwt())
        .contentType(MediaType.APPLICATION_JSON)
        .accept(MediaType.TEXT_EVENT_STREAM)
        .content(body);
  }

  private static MockHttpServletRequestBuilder run(String body) {
    return post("/tests/run").with(jwt()).contentType(MediaType.APPLICATION_JSON).content(body);
  }
}
