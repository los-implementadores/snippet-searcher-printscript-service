package org.snippetsearcher.printscript.feature.formatting.api;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** {@code POST /format} with the real PrintScript engine and the user's saved rules behind it. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FormatIntegrationTest {

  @Autowired private MockMvc mvc;

  /** Each test has its own user: the in-memory database is shared by the whole run. */
  private final String user = "user-" + UUID.randomUUID();

  @Test
  void formatsWithPrintScriptsDefaultsWhenTheUserSavedNothing() throws Exception {
    mvc.perform(format("let x:number=5;println(x);", "1.0"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content").value("let x: number = 5;\n\nprintln(x);"));
  }

  @Test
  void indentsTheIfWithTheSavedIndentation() throws Exception {
    saveFormatRules("[{\"id\": \"indentSize\", \"isActive\": true, \"value\": 2}]");

    mvc.perform(format("if (true) {\nprintln(1);\n}\n", "1.1"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content").value("if (true) {\n  println(1);\n}\n"));
  }

  @Test
  void spacesAroundAssignAndColonFollowTheSavedRules() throws Exception {
    saveFormatRules(
        "[{\"id\": \"spaceBeforeColon\", \"isActive\": true, \"value\": true},"
            + " {\"id\": \"spaceAfterColon\", \"isActive\": true, \"value\": true},"
            + " {\"id\": \"spaceAroundAssign\", \"isActive\": true, \"value\": false}]");

    mvc.perform(format("let x:number=5;", "1.0"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content").value("let x : number=5;"));
  }

  @Test
  void addsTheSavedBlankLinesBeforePrintln() throws Exception {
    saveFormatRules("[{\"id\": \"newlineBeforePrintln\", \"isActive\": true, \"value\": 2}]");

    mvc.perform(format("let x: number = 5;\nprintln(x);\n", "1.0"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content").value("let x: number = 5;\n\n\nprintln(x);\n"));
  }

  @Test
  void aSnippetThatDoesNotCompileAnswers422WithItsPosition() throws Exception {
    mvc.perform(format("let x: number = 5;\nlet y: number = ;\n", "1.0"))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.violations[0].rule").value("syntax-error"))
        .andExpect(jsonPath("$.violations[0].line").value(2))
        .andExpect(jsonPath("$.violations[0].column").isNumber());
  }

  @Test
  void rejectsAnUnknownVersion() throws Exception {
    mvc.perform(format("println(1);", "9.9")).andExpect(status().isBadRequest());
  }

  private void saveFormatRules(String body) throws Exception {
    mvc.perform(
            put("/rules/format")
                .with(jwt().jwt(token -> token.subject(user)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isOk());
  }

  private MockHttpServletRequestBuilder format(String content, String version) {
    String escaped = content.replace("\n", "\\n");
    return post("/format")
        .with(jwt().jwt(token -> token.subject(user)))
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"content\": \"" + escaped + "\", \"version\": \"" + version + "\"}");
  }
}
