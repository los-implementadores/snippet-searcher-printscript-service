package org.snippetsearcher.printscript.feature.validation.api;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** {@code POST /validate} with the real PrintScript engine behind it. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ValidationIntegrationTest {

  @Autowired private MockMvc mvc;

  @Test
  void acceptsAValidSnippet() throws Exception {
    mvc.perform(
            validate(
                "{\"content\": \"let x: number = 5;\\nprintln(x);\\n\", \"version\": \"1.0\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.violations").isEmpty());
  }

  @Test
  void reportsASyntaxErrorWithItsPosition() throws Exception {
    mvc.perform(
            validate(
                "{\"content\": \"let x: number = 5;\\nlet y: number = ;\\n\", \"version\": \"1.0\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.violations[0].rule").value("syntax-error"))
        .andExpect(jsonPath("$.violations[0].line").value(2))
        .andExpect(jsonPath("$.violations[0].column").isNumber());
  }

  @Test
  void reportsATypeError() throws Exception {
    mvc.perform(validate("{\"content\": \"let x: number = \\\"hello\\\";\", \"version\": \"1.0\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.violations[0].rule").value("semantic-error"))
        .andExpect(jsonPath("$.violations[0].line").value(1));
  }

  @Test
  void rejectsAnUnknownVersion() throws Exception {
    mvc.perform(validate("{\"content\": \"println(1);\", \"version\": \"9.9\"}"))
        .andExpect(status().isBadRequest());
  }

  private static MockHttpServletRequestBuilder validate(String body) {
    return post("/validate").with(jwt()).contentType(MediaType.APPLICATION_JSON).content(body);
  }
}
