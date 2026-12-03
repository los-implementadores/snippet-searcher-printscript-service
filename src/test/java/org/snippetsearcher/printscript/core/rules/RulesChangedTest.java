package org.snippetsearcher.printscript.core.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.snippetsearcher.printscript.core.language.InvalidRulesException;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.language.RuleSpec;
import org.snippetsearcher.printscript.core.language.RuleSpec.ValueType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code lint-rules-changed} and {@code format-rules-changed} (#11): a {@code PUT} that changes the
 * effective rules leaves one event in the outbox (the relay is off in tests), in the same
 * transaction as the rules. The engine is a double with one rule of each kind.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RulesChangedTest {

  private static final String LINT_RULE = "noPrintlnExpressions";
  private static final String INDENT = "indentSize";

  @Autowired private MockMvc mvc;
  @Autowired private RulesService rules;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private ObjectMapper json;
  @Autowired private TransactionTemplate transaction;

  @MockitoBean private LanguageEngine engine;

  /** Each test has its own owner: the in-memory database is shared by the run. */
  private final String owner = "auth0|" + UUID.randomUUID();

  @BeforeEach
  void engineKnowsOneRuleOfEachKind() {
    when(engine.lintRuleSpecs()).thenReturn(List.of(RuleSpec.flag(LINT_RULE)));
    when(engine.defaultLintRules()).thenReturn(Map.of());
    when(engine.formatRuleSpecs())
        .thenReturn(List.of(new RuleSpec(INDENT, ValueType.INTEGER, INDENT)));
    when(engine.defaultFormatRules()).thenReturn(Map.of(INDENT, 4));
  }

  @Test
  void changingTheLintRulesPublishesLintRulesChanged() throws Exception {
    mvc.perform(
            put("/rules/lint")
                .with(jwt().jwt(token -> token.subject(owner)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("[{\"id\": \"" + LINT_RULE + "\", \"isActive\": true}]"))
        .andExpect(status().isOk());

    JsonNode event = onlyEvent(RulesChanged.LINT_TYPE);
    assertThat(event.get("ownerId").asString()).isEqualTo(owner);
    assertThat(event.get("language").asString()).isEqualTo("printscript");
  }

  @Test
  void changingTheFormatRulesPublishesFormatRulesChanged() {
    rules.replace(owner, RuleKind.FORMAT, List.of(new Rule(INDENT, null, true, 2)));

    JsonNode event = onlyEvent(RulesChanged.FORMAT_TYPE);
    assertThat(event.get("ownerId").asString()).isEqualTo(owner);
    assertThat(event.get("language").asString()).isEqualTo("printscript");
  }

  @Test
  void savingTheDefaultsPublishesNothing() {
    rules.replace(owner, RuleKind.FORMAT, List.of(new Rule(INDENT, null, true, 4)));
    rules.replace(owner, RuleKind.LINT, List.of(new Rule(LINT_RULE, null, false, null)));
    rules.replace(owner, RuleKind.LINT, List.of());

    assertThat(outbox()).isEmpty();
  }

  @Test
  void savingTheSameRulesAgainPublishesOnlyOnce() {
    List<Rule> twoSpaces = List.of(new Rule(INDENT, null, true, 2));
    rules.replace(owner, RuleKind.FORMAT, twoSpaces);
    rules.replace(owner, RuleKind.FORMAT, twoSpaces);

    assertThat(outbox()).hasSize(1);
  }

  @Test
  void goingBackToTheDefaultsIsAChange() {
    rules.replace(owner, RuleKind.FORMAT, List.of(new Rule(INDENT, null, true, 2)));
    rules.replace(owner, RuleKind.FORMAT, List.of());

    assertThat(outbox())
        .extracting(row -> row.get("type"))
        .containsExactly(RulesChanged.FORMAT_TYPE, RulesChanged.FORMAT_TYPE);
  }

  @Test
  void theValueOfAnInactiveRuleDoesNotReachTheEngine() {
    rules.replace(owner, RuleKind.FORMAT, List.of(new Rule(INDENT, null, false, 4)));
    rules.replace(owner, RuleKind.FORMAT, List.of(new Rule(INDENT, null, false, 8)));

    assertThat(outbox()).hasSize(1);
  }

  @Test
  void invalidRulesPublishNothing() {
    assertThatThrownBy(
            () -> rules.replace(owner, RuleKind.FORMAT, List.of(new Rule(INDENT, null, true, -1))))
        .isInstanceOf(InvalidRulesException.class);

    assertThat(outbox()).isEmpty();
  }

  @Test
  void ifTheTransactionRollsBackNeitherTheRulesNorTheEventAreSaved() {
    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status -> {
                      rules.replace(
                          owner, RuleKind.FORMAT, List.of(new Rule(INDENT, null, true, 2)));
                      assertThat(outbox()).hasSize(1);
                      throw new IllegalStateException("fails after saving");
                    }))
        .isInstanceOf(IllegalStateException.class);

    assertThat(outbox()).isEmpty();
    assertThat(rules.formatConfig(owner)).isEqualTo(Map.of(INDENT, 4));
  }

  private JsonNode onlyEvent(String type) {
    List<Map<String, Object>> published = outbox();
    assertThat(published).hasSize(1);
    assertThat(published.get(0).get("type")).isEqualTo(type);
    return json.readTree((String) published.get(0).get("payload"));
  }

  private List<Map<String, Object>> outbox() {
    return jdbc.queryForList(
        "SELECT type, payload FROM outbox_message WHERE payload LIKE ? ORDER BY created_at",
        "%" + owner + "%");
  }
}
