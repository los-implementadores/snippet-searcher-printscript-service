package org.snippetsearcher.printscript.feature.testing.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** {@code POST /tests/run} with the real PrintScript engine behind it. */
@SpringBootTest(properties = "execution.max-outputs=3")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TestRunIntegrationTest {

  @Autowired private MockMvc mvc;

  @Test
  void succeedsWhenTheSnippetPrintsTheExpectedOutputs() throws Exception {
    mvc.perform(
            run(
                """
                {"content": "const n: number = readInput(\\"N?\\");\\nprintln(n + 1);\\n",
                 "version": "1.1", "inputs": ["4"], "expectedOutputs": ["N?", "5"]}
                """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value("success"))
        .andExpect(jsonPath("$.outputs[1]").value("5"))
        .andExpect(jsonPath("$.error").doesNotExist());
  }

  @Test
  void failsWhenAnOutputIsDifferent() throws Exception {
    mvc.perform(
            run(
                """
                {"content": "println(1 + 1);", "version": "1.0", "expectedOutputs": ["3"]}
                """))
        .andExpect(jsonPath("$.result").value("fail"))
        .andExpect(jsonPath("$.outputs[0]").value("2"))
        .andExpect(jsonPath("$.error").value("Output 1: expected \"3\" but got \"2\""));
  }

  @Test
  void failsWhenInputsAreMissing() throws Exception {
    mvc.perform(
            run(
                """
                {"content": "const n: string = readInput(\\"Name?\\");\\nprintln(n);\\n",
                 "version": "1.1", "expectedOutputs": ["Name?", "Ana"]}
                """))
        .andExpect(jsonPath("$.result").value("fail"))
        .andExpect(jsonPath("$.outputs[0]").value("Name?"))
        .andExpect(jsonPath("$.error").value(startsWith("runtime-error")));
  }

  @Test
  void failsOnASemanticError() throws Exception {
    mvc.perform(
            run(
                """
                {"content": "println(1);\\nlet x: number = \\"a\\";\\n", "version": "1.0",
                 "expectedOutputs": ["1"]}
                """))
        .andExpect(jsonPath("$.result").value("fail"))
        .andExpect(jsonPath("$.error").value(startsWith("semantic-error")));
  }

  @Test
  void stopsASnippetThatPrintsTooMuch() throws Exception {
    mvc.perform(
            run(
                """
                {"content": "println(1);\\nprintln(2);\\nprintln(3);\\nprintln(4);\\nprintln(5);\\n",
                 "version": "1.0", "expectedOutputs": ["1", "2", "3", "4", "5"]}
                """))
        .andExpect(jsonPath("$.result").value("fail"))
        .andExpect(jsonPath("$.outputs.length()").value(3))
        .andExpect(jsonPath("$.error").value(startsWith("output-limit")));
  }

  /**
   * In another group's evaluation a snippet read the stack's real variables with {@code readEnv}.
   * Here {@code readEnv} only sees the request's map, so the variable is not defined, even though
   * it exists in the process running the service.
   */
  @ParameterizedTest
  @ValueSource(strings = {"PATH", "HOME", "DB_PASSWORD"})
  void readEnvDoesNotSeeTheServiceEnvironment(String variable) throws Exception {
    String serverValue = System.getenv(variable);
    // Gradle sets DB_PASSWORD for the tests; run from an IDE, it may not exist
    assumeTrue(serverValue != null, variable + " is not set in this process");

    String body =
        mvc.perform(
                run(
                    "{\"content\": \"println(readEnv(\\\""
                        + variable
                        + "\\\"));\", \"version\": \"1.1\", \"expectedOutputs\": []}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.result").value("fail"))
            .andExpect(jsonPath("$.outputs").isEmpty())
            .andExpect(jsonPath("$.error").value(containsString("not defined")))
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(body).doesNotContain(serverValue);
  }

  @Test
  void readEnvSeesTheRequestEnvironment() throws Exception {
    mvc.perform(
            run(
                """
                {"content": "println(readEnv(\\"PATH\\"));", "version": "1.1",
                 "env": {"PATH": "/fake"}, "expectedOutputs": ["/fake"]}
                """))
        .andExpect(jsonPath("$.result").value("success"));
  }

  @Test
  void rejectsAnUnknownVersion() throws Exception {
    mvc.perform(run("{\"content\": \"println(1);\", \"version\": \"9.9\"}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  void streamsEachOutputAndThenTheResult() throws Exception {
    MvcResult started =
        mvc.perform(
                stream(
                    """
                    {"content": "const n: number = readInput(\\"N?\\");\\nprintln(n + 1);\\n",
                     "version": "1.1", "inputs": ["4"], "expectedOutputs": ["N?", "5"]}
                    """))
            .andExpect(request().asyncStarted())
            .andReturn();
    started.getAsyncResult(5_000);

    String events = started.getResponse().getContentAsString();
    assertThat(events)
        .containsSubsequence(
            "event:output",
            "\"line\":\"N?\"",
            "event:output",
            "\"line\":\"5\"",
            "event:finished",
            "\"result\":\"success\"");
  }

  @Test
  void anUnknownVersionIsABadRequestBeforeTheStreamStarts() throws Exception {
    mvc.perform(stream("{\"content\": \"println(1);\", \"version\": \"9.9\"}"))
        .andExpect(request().asyncNotStarted())
        .andExpect(status().isBadRequest());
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
