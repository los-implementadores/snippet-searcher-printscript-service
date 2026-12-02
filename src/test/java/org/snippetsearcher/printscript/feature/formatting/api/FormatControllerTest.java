package org.snippetsearcher.printscript.feature.formatting.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.printscript.core.language.InvalidRulesException;
import org.snippetsearcher.printscript.core.language.InvalidSnippetException;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.language.UnsupportedVersionException;
import org.snippetsearcher.printscript.core.language.Violation;
import org.snippetsearcher.printscript.core.rules.RulesService;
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
class FormatControllerTest {

  private static final String SNIPPET = "let x:number=5;";
  private static final String BODY = "{\"content\": \"let x:number=5;\", \"version\": \"1.0\"}";
  private static final Map<String, Object> ALICE_RULES = Map.of("indentSize", 2);

  @Autowired private MockMvc mvc;

  @MockitoBean private LanguageEngine engine;

  @MockitoBean private RulesService rules;

  @Test
  void formatsWithTheRulesOfTheUserInTheToken() throws Exception {
    when(rules.formatConfig("alice")).thenReturn(ALICE_RULES);
    when(engine.format(SNIPPET, "1.0", ALICE_RULES)).thenReturn("let x: number = 5;\n");

    mvc.perform(format("alice", BODY))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.content").value("let x: number = 5;\n"));
  }

  @Test
  void aSnippetThatDoesNotCompileAnswers422WithTheViolation() throws Exception {
    when(rules.formatConfig("alice")).thenReturn(ALICE_RULES);
    when(engine.format(SNIPPET, "1.0", ALICE_RULES))
        .thenThrow(
            new InvalidSnippetException(
                new Violation(LanguageEngine.SYNTAX_ERROR, "Expected an expression", 1, 17)));

    mvc.perform(format("alice", BODY))
        .andExpect(status().isUnprocessableContent())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.violations.length()").value(1))
        .andExpect(jsonPath("$.violations[0].rule").value("syntax-error"))
        .andExpect(jsonPath("$.violations[0].message").value("Expected an expression"))
        .andExpect(jsonPath("$.violations[0].line").value(1))
        .andExpect(jsonPath("$.violations[0].column").value(17));
  }

  @Test
  void anUnknownVersionIsABadRequest() throws Exception {
    when(rules.formatConfig("alice")).thenReturn(ALICE_RULES);
    when(engine.format(SNIPPET, "9.9", ALICE_RULES))
        .thenThrow(new UnsupportedVersionException("Unknown PrintScript version: 9.9"));

    mvc.perform(format("alice", "{\"content\": \"let x:number=5;\", \"version\": \"9.9\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.detail").value("Unknown PrintScript version: 9.9"));
  }

  @Test
  void savedRulesTheEngineRejectsAreABadRequest() throws Exception {
    when(rules.formatConfig("alice")).thenReturn(ALICE_RULES);
    when(engine.format(SNIPPET, "1.0", ALICE_RULES))
        .thenThrow(new InvalidRulesException("Invalid formatting rules: indentSize"));

    mvc.perform(format("alice", BODY))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
  }

  @Test
  void aRequestWithoutContentIsABadRequest() throws Exception {
    mvc.perform(format("alice", "{\"version\": \"1.0\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));

    verify(engine, never()).format(any(), any(), any());
  }

  @Test
  void aRequestWithoutVersionIsABadRequest() throws Exception {
    mvc.perform(format("alice", "{\"content\": \"let x:number=5;\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));

    verify(engine, never()).format(any(), any(), any());
  }

  @Test
  void aBodyThatIsNotJsonIsABadRequest() throws Exception {
    mvc.perform(format("alice", "not json"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));

    verify(engine, never()).format(any(), any(), any());
  }

  @Test
  void needsAToken() throws Exception {
    mvc.perform(post("/format").contentType(MediaType.APPLICATION_JSON).content(BODY))
        .andExpect(status().isUnauthorized());

    verify(engine, never()).format(any(), any(), any());
  }

  private static MockHttpServletRequestBuilder format(String user, String body) {
    return post("/format")
        .with(jwt().jwt(token -> token.subject(user)))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }
}
