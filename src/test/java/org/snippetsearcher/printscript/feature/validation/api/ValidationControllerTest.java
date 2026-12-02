package org.snippetsearcher.printscript.feature.validation.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.Test;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ValidationControllerTest {

  private static final String SNIPPET = "let x: number = 5;";

  @Autowired private MockMvc mvc;

  @MockitoBean private LanguageEngine engine;

  @Test
  void aValidSnippetHasNoViolations() throws Exception {
    when(engine.validate(SNIPPET, "1.0")).thenReturn(List.of());

    mvc.perform(validate("{\"content\": \"let x: number = 5;\", \"version\": \"1.0\"}"))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.violations").isEmpty());
  }

  @Test
  void anInvalidSnippetAnswers200WithTheRuleAndItsPosition() throws Exception {
    when(engine.validate(SNIPPET, "1.0"))
        .thenReturn(
            List.of(
                new Violation(
                    LanguageEngine.SEMANTIC_ERROR, "Expected number, got string", 2, 17)));

    mvc.perform(validate("{\"content\": \"let x: number = 5;\", \"version\": \"1.0\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.violations.length()").value(1))
        .andExpect(jsonPath("$.violations[0].rule").value("semantic-error"))
        .andExpect(jsonPath("$.violations[0].message").value("Expected number, got string"))
        .andExpect(jsonPath("$.violations[0].line").value(2))
        .andExpect(jsonPath("$.violations[0].column").value(17));
  }

  @Test
  void anUnknownVersionIsABadRequest() throws Exception {
    when(engine.validate(SNIPPET, "9.9"))
        .thenThrow(new UnsupportedVersionException("Unknown PrintScript version: 9.9"));

    mvc.perform(validate("{\"content\": \"let x: number = 5;\", \"version\": \"9.9\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.detail").value("Unknown PrintScript version: 9.9"));
  }

  @Test
  void aRequestWithoutContentIsABadRequest() throws Exception {
    mvc.perform(validate("{\"version\": \"1.0\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));

    verify(engine, never()).validate(any(), any());
  }

  @Test
  void aRequestWithoutVersionIsABadRequest() throws Exception {
    mvc.perform(validate("{\"content\": \"let x: number = 5;\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));

    verify(engine, never()).validate(any(), any());
  }

  @Test
  void needsAToken() throws Exception {
    mvc.perform(
            post("/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\": \"let x: number = 5;\", \"version\": \"1.0\"}"))
        .andExpect(status().isUnauthorized());

    verify(engine, never()).validate(any(), any());
  }

  private static MockHttpServletRequestBuilder validate(String body) {
    return post("/validate").with(jwt()).contentType(MediaType.APPLICATION_JSON).content(body);
  }
}
