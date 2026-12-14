package org.snippetsearcher.printscript.core.rules.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.language.RuleSpec;
import org.snippetsearcher.printscript.core.language.RuleSpec.ValueType;
import org.snippetsearcher.printscript.core.rules.RulesService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RulesControllerTest {

  @Autowired private MockMvc mvc;

  @Autowired private RulesService rules;

  @MockitoBean private LanguageEngine engine;

  /** Each test has its own users: the in-memory database is shared by the whole run. */
  private final String alice = "alice-" + UUID.randomUUID();

  private final String bob = "bob-" + UUID.randomUUID();

  @BeforeEach
  void engineRules() {
    when(engine.lintRuleSpecs())
        .thenReturn(
            List.of(
                new RuleSpec("naming", ValueType.TEXT, "namingFormat"),
                RuleSpec.flag("unused"),
                RuleSpec.flag("strict")));
    Map<String, Object> lintDefaults = new LinkedHashMap<>();
    lintDefaults.put("naming", true);
    lintDefaults.put("namingFormat", "camelCase");
    lintDefaults.put("unused", true);
    when(engine.defaultLintRules()).thenReturn(lintDefaults);

    when(engine.formatRuleSpecs())
        .thenReturn(
            List.of(
                new RuleSpec("indent", ValueType.INTEGER, "indent"),
                new RuleSpec("spaceBeforeColon", ValueType.BOOLEAN, "spaceBeforeColon"),
                new RuleSpec("blankLines", ValueType.INTEGER, "blankLines")));
    when(engine.defaultFormatRules()).thenReturn(Map.of("indent", 4, "spaceBeforeColon", false));
  }

  @Test
  void aUserWhoSavedNothingGetsTheDefaultLintRules() throws Exception {
    mvc.perform(get("/rules/lint").with(user(alice)))
        .andExpect(status().isOk())
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.length()").value(3))
        .andExpect(jsonPath("$[0].id").value("naming"))
        .andExpect(jsonPath("$[0].name").value("naming"))
        .andExpect(jsonPath("$[0].isActive").value(true))
        .andExpect(jsonPath("$[0].value").value("camelCase"))
        .andExpect(jsonPath("$[1].id").value("unused"))
        .andExpect(jsonPath("$[1].isActive").value(true))
        .andExpect(jsonPath("$[1].value").doesNotExist())
        .andExpect(jsonPath("$[2].id").value("strict"))
        .andExpect(jsonPath("$[2].isActive").value(false));
  }

  @Test
  void aUserWhoSavedNothingGetsTheDefaultFormatRules() throws Exception {
    mvc.perform(get("/rules/format").with(user(alice)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value("indent"))
        .andExpect(jsonPath("$[0].isActive").value(true))
        .andExpect(jsonPath("$[0].value").value(4))
        .andExpect(jsonPath("$[1].id").value("spaceBeforeColon"))
        .andExpect(jsonPath("$[1].isActive").value(true))
        .andExpect(jsonPath("$[1].value").value(false))
        .andExpect(jsonPath("$[2].id").value("blankLines"))
        .andExpect(jsonPath("$[2].isActive").value(false))
        .andExpect(jsonPath("$[2].value").value(0));
  }

  /** The UI only shows a field for a rule that brings a value, and sends back what it shows. */
  @Test
  void aRuleWithoutDefaultBringsTheZeroOfItsType() throws Exception {
    when(engine.lintRuleSpecs())
        .thenReturn(
            List.of(
                new RuleSpec("strictTypes", ValueType.BOOLEAN, "strictTypes"),
                new RuleSpec("prefix", ValueType.TEXT, "prefix")));
    when(engine.defaultLintRules()).thenReturn(Map.of());

    mvc.perform(get("/rules/lint").with(user(alice)))
        .andExpect(jsonPath("$[0].isActive").value(false))
        .andExpect(jsonPath("$[0].value").value(false))
        .andExpect(jsonPath("$[1].isActive").value(false))
        .andExpect(jsonPath("$[1].value").doesNotExist());
  }

  @Test
  void anInactiveRuleSavedWithoutValueBringsTheZeroOfItsType() throws Exception {
    mvc.perform(replace("/rules/format", alice, "[{\"id\": \"blankLines\", \"isActive\": false}]"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[2].isActive").value(false))
        .andExpect(jsonPath("$[2].value").value(0));
  }

  @Test
  void savedRulesAreReturnedAndReadBack() throws Exception {
    String body =
        """
        [{"id": "naming", "name": "naming", "isActive": true, "value": "snake_case"},
         {"id": "unused", "name": "unused", "isActive": false}]
        """;

    mvc.perform(replace("/rules/lint", alice, body))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(3))
        .andExpect(jsonPath("$[0].value").value("snake_case"))
        .andExpect(jsonPath("$[1].isActive").value(false));

    mvc.perform(get("/rules/lint").with(user(alice)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].isActive").value(true))
        .andExpect(jsonPath("$[0].value").value("snake_case"))
        .andExpect(jsonPath("$[1].isActive").value(false))
        .andExpect(jsonPath("$[2].isActive").value(false));
  }

  @Test
  void aPutReplacesWhatWasSavedBefore() throws Exception {
    mvc.perform(replace("/rules/format", alice, "[{\"id\": \"indent\", \"isActive\": false}]"))
        .andExpect(status().isOk());
    mvc.perform(
            replace(
                "/rules/format",
                alice,
                "[{\"id\": \"blankLines\", \"isActive\": true, \"value\": 2}]"))
        .andExpect(status().isOk());

    mvc.perform(get("/rules/format").with(user(alice)))
        .andExpect(jsonPath("$[0].isActive").value(true))
        .andExpect(jsonPath("$[0].value").value(4))
        .andExpect(jsonPath("$[2].isActive").value(true))
        .andExpect(jsonPath("$[2].value").value(2));
  }

  @Test
  void eachUserSeesOnlyTheirOwnRules() throws Exception {
    mvc.perform(
            replace(
                "/rules/format", alice, "[{\"id\": \"indent\", \"isActive\": true, \"value\": 2}]"))
        .andExpect(status().isOk());

    mvc.perform(get("/rules/format").with(user(bob))).andExpect(jsonPath("$[0].value").value(4));
    mvc.perform(get("/rules/format").with(user(alice))).andExpect(jsonPath("$[0].value").value(2));
  }

  @Test
  void lintAndFormatRulesAreSavedApart() throws Exception {
    mvc.perform(replace("/rules/lint", alice, "[{\"id\": \"unused\", \"isActive\": false}]"))
        .andExpect(status().isOk());
    mvc.perform(replace("/rules/format", alice, "[{\"id\": \"indent\", \"isActive\": false}]"))
        .andExpect(status().isOk());

    mvc.perform(get("/rules/lint").with(user(alice)))
        .andExpect(jsonPath("$[1].isActive").value(false));
  }

  /** A {@code PUT} with an invalid rule answers 400 and saves nothing. */
  @Nested
  class InvalidRules {

    @Test
    void anUnknownRuleIsABadRequest() throws Exception {
      mvc.perform(replace("/rules/lint", alice, "[{\"id\": \"indent\", \"isActive\": true}]"))
          .andExpect(status().isBadRequest())
          .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
          .andExpect(jsonPath("$.detail").value("Unknown lint rule: indent"));
    }

    @Test
    void aTextIndentationIsABadRequest() throws Exception {
      mvc.perform(
              replace(
                  "/rules/format",
                  alice,
                  "[{\"id\": \"indent\", \"isActive\": true, \"value\": \"4\"}]"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.detail").value("Rule indent needs a non-negative whole number"));
    }

    @Test
    void aNegativeOrFractionalNumberIsABadRequest() throws Exception {
      mvc.perform(
              replace(
                  "/rules/format",
                  alice,
                  "[{\"id\": \"indent\", \"isActive\": true, \"value\": -1}]"))
          .andExpect(status().isBadRequest());
      mvc.perform(
              replace(
                  "/rules/format",
                  alice,
                  "[{\"id\": \"indent\", \"isActive\": true, \"value\": 2.5}]"))
          .andExpect(status().isBadRequest());
    }

    @Test
    void aBooleanRuleNeedsABoolean() throws Exception {
      mvc.perform(
              replace(
                  "/rules/format",
                  alice,
                  "[{\"id\": \"spaceBeforeColon\", \"isActive\": true, \"value\": \"yes\"}]"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.detail").value("Rule spaceBeforeColon needs true or false"));
    }

    @Test
    void aTextRuleNeedsAText() throws Exception {
      mvc.perform(
              replace(
                  "/rules/lint", alice, "[{\"id\": \"naming\", \"isActive\": true, \"value\": 3}]"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.detail").value("Rule naming needs a text"));
    }

    @Test
    void anActiveRuleWithoutValueOrDefaultIsABadRequest() throws Exception {
      mvc.perform(replace("/rules/format", alice, "[{\"id\": \"blankLines\", \"isActive\": true}]"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.detail").value("Rule blankLines needs a value"));
    }

    @Test
    void aRepeatedRuleIsABadRequest() throws Exception {
      mvc.perform(
              replace(
                  "/rules/lint",
                  alice,
                  "[{\"id\": \"unused\", \"isActive\": true}, {\"id\": \"unused\", \"isActive\": false}]"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.detail").value("Rule unused appears more than once"));
    }

    @Test
    void aRuleWithoutIdOrIsActiveIsABadRequest() throws Exception {
      mvc.perform(replace("/rules/lint", alice, "[{\"isActive\": true}]"))
          .andExpect(status().isBadRequest());
      mvc.perform(replace("/rules/lint", alice, "[{\"id\": \"unused\"}]"))
          .andExpect(status().isBadRequest());
    }

    @Test
    void anInvalidPutKeepsWhatWasSaved() throws Exception {
      mvc.perform(
              replace(
                  "/rules/format",
                  alice,
                  "[{\"id\": \"indent\", \"isActive\": true, \"value\": 2}]"))
          .andExpect(status().isOk());
      mvc.perform(
              replace(
                  "/rules/format",
                  alice,
                  "[{\"id\": \"indent\", \"isActive\": true, \"value\": 8}, {\"id\": \"nope\", \"isActive\": true}]"))
          .andExpect(status().isBadRequest());

      mvc.perform(get("/rules/format").with(user(alice)))
          .andExpect(jsonPath("$[0].value").value(2));
    }
  }

  @Test
  void needsAToken() throws Exception {
    mvc.perform(get("/rules/lint")).andExpect(status().isUnauthorized());
    mvc.perform(put("/rules/format").contentType(MediaType.APPLICATION_JSON).content("[]"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void theConfigForTheEngineHasOnlyTheActiveRulesWithTheirValues() throws Exception {
    mvc.perform(
            replace(
                "/rules/lint",
                alice,
                """
                [{"id": "naming", "isActive": true, "value": "snake_case"},
                 {"id": "unused", "isActive": false},
                 {"id": "strict", "isActive": true}]
                """))
        .andExpect(status().isOk());
    mvc.perform(
            replace(
                "/rules/format",
                alice,
                "[{\"id\": \"indent\", \"isActive\": false},"
                    + " {\"id\": \"blankLines\", \"isActive\": true, \"value\": 0}]"))
        .andExpect(status().isOk());

    assertThat(rules.lintConfig(alice))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of("naming", true, "namingFormat", "snake_case", "strict", true));
    assertThat(rules.formatConfig(alice))
        .containsExactlyInAnyOrderEntriesOf(Map.of("spaceBeforeColon", false, "blankLines", 0));
  }

  @Test
  void theConfigOfAUserWhoSavedNothingIsTheEngineDefault() {
    assertThat(rules.lintConfig(alice))
        .containsExactlyInAnyOrderEntriesOf(engine.defaultLintRules());
    assertThat(rules.formatConfig(alice))
        .containsExactlyInAnyOrderEntriesOf(engine.defaultFormatRules());
  }

  private static RequestPostProcessor user(String subject) {
    return jwt().jwt(token -> token.subject(subject));
  }

  private static MockHttpServletRequestBuilder replace(String path, String subject, String body) {
    return put(path).with(user(subject)).contentType(MediaType.APPLICATION_JSON).content(body);
  }
}
