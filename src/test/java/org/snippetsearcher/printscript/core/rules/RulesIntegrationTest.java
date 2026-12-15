package org.snippetsearcher.printscript.core.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.language.Violation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** {@code /rules} with the real PrintScript engine and the Flyway schema behind it. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RulesIntegrationTest {

  private static final String UNUSED_VARIABLE = "let unused: number = 1;\n";

  @Autowired private MockMvc mvc;

  @Autowired private RulesService rules;

  @Autowired private LanguageEngine engine;

  private final String user = "user-" + UUID.randomUUID();

  @Test
  void aNewUserGetsPrintScriptsDefaults() throws Exception {
    mvc.perform(get("/rules/lint").with(jwt().jwt(token -> token.subject(user))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.id == 'activeNamingConvention')].isActive").value(true))
        .andExpect(jsonPath("$[?(@.id == 'activeNamingConvention')].value").value("camelCase"))
        .andExpect(jsonPath("$[?(@.id == 'activeUnusedVariables')].isActive").value(true));

    mvc.perform(get("/rules/format").with(jwt().jwt(token -> token.subject(user))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.id == 'indentSize')].value").value(4))
        .andExpect(jsonPath("$[?(@.id == 'if-brace-same-line')].isActive").value(false));
  }

  @Test
  void theConfigOfANewUserIsTheEngineDefault() {
    assertThat(rules.lintConfig(user)).isEqualTo(engine.defaultLintRules());
    assertThat(rules.formatConfig(user)).isEqualTo(engine.defaultFormatRules());
  }

  @Test
  void turningARuleOffReachesTheLinter() throws Exception {
    assertThat(engine.lint(UNUSED_VARIABLE, "1.0", rules.lintConfig(user)))
        .extracting(Violation::rule)
        .isNotEmpty();

    mvc.perform(
            replace(
                "/rules/lint",
                "[{\"id\": \"activeUnusedVariables\", \"isActive\": false},"
                    + " {\"id\": \"activeNamingConvention\", \"isActive\": false}]"))
        .andExpect(status().isOk());

    assertThat(engine.lint(UNUSED_VARIABLE, "1.0", rules.lintConfig(user))).isEmpty();
  }

  @Test
  void aSavedIndentationReachesTheFormatter() throws Exception {
    String snippet = "if (true) {\nprintln(1);\n}\n";
    mvc.perform(
            replace(
                "/rules/format", "[{\"id\": \"indentSize\", \"isActive\": true, \"value\": 2}]"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.id == 'indentSize')].value").value(2));

    assertThat(engine.format(snippet, "1.1", rules.formatConfig(user))).contains("\n  println(1);");
  }

  /**
   * What the UI does: it reads every rule, turns one on and sends the whole list back. {@code
   * line-breaks-after-println} has no default in PrintScript; without a value in the {@code GET},
   * the UI showed no field for it and the {@code PUT} failed with "needs a value".
   */
  @Test
  void aRuleWithoutDefaultCanBeTurnedOnWithTheValueTheGetBrings() throws Exception {
    String saved =
        mvc.perform(get("/rules/format").with(jwt().jwt(token -> token.subject(user))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[?(@.id == 'line-breaks-after-println')].isActive").value(false))
            .andExpect(jsonPath("$[?(@.id == 'line-breaks-after-println')].value").value(0))
            .andReturn()
            .getResponse()
            .getContentAsString();
    String turnedOn =
        JsonPath.parse(saved)
            .set("$[?(@.id == 'line-breaks-after-println')].isActive", true)
            .jsonString();

    mvc.perform(replace("/rules/format", turnedOn))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[?(@.id == 'line-breaks-after-println')].isActive").value(true));

    assertThat(rules.formatConfig(user)).containsEntry("line-breaks-after-println", 0);
  }

  @Test
  void anUnknownNamingConventionIsABadRequestAndKeepsTheSavedRules() throws Exception {
    mvc.perform(
            replace("/rules/lint", "[{\"id\": \"activeUnusedVariables\", \"isActive\": false}]"))
        .andExpect(status().isOk());
    Map<String, Object> saved = rules.lintConfig(user);

    mvc.perform(
            replace(
                "/rules/lint",
                "[{\"id\": \"activeNamingConvention\", \"isActive\": true,"
                    + " \"value\": \"PascalCase\"}]"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value(containsString("PascalCase")));

    assertThat(rules.lintConfig(user)).isEqualTo(saved);
  }

  @Test
  void anIndentationThatIsNotANumberIsABadRequest() throws Exception {
    mvc.perform(
            replace(
                "/rules/format",
                "[{\"id\": \"indentSize\", \"isActive\": true, \"value\": \"two\"}]"))
        .andExpect(status().isBadRequest());
  }

  private MockHttpServletRequestBuilder replace(String path, String body) {
    return put(path)
        .with(jwt().jwt(token -> token.subject(user)))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body);
  }
}
