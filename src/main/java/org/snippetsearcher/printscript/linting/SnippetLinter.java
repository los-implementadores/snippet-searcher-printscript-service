package org.snippetsearcher.printscript.linting;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snippetsearcher.printscript.events.EventPublisher;
import org.snippetsearcher.printscript.events.UnprocessableMessageException;
import org.snippetsearcher.printscript.language.InvalidRulesException;
import org.snippetsearcher.printscript.language.LanguageEngine;
import org.snippetsearcher.printscript.language.UnsupportedVersionException;
import org.snippetsearcher.printscript.rules.RulesService;
import org.springframework.stereotype.Service;

/**
 * Lints a snippet with its owner's rules and publishes the result as {@code lint-finished}.
 *
 * <p>A snippet that does not compile is a result too: its {@code lint-finished} has the error as
 * its only violation, and it is not retried. An unknown version or rules the engine rejects can't
 * be fixed by retrying either, so the message goes to the dead letter stream.
 */
@Service
public class SnippetLinter {

  private static final Logger LOGGER = LoggerFactory.getLogger(SnippetLinter.class);

  private final LanguageEngine engine;
  private final RulesService rules;
  private final EventPublisher events;

  public SnippetLinter(LanguageEngine engine, RulesService rules, EventPublisher events) {
    this.engine = engine;
    this.rules = rules;
    this.events = events;
  }

  /** Runs inside the dispatcher's transaction, so the result is published only if it commits. */
  public void lint(
      String snippetId, String ownerId, String version, String content, long revision) {
    List<LintFinished.LintViolation> violations;
    try {
      violations =
          engine.lint(content, version, rules.lintConfig(ownerId)).stream()
              .map(LintFinished.LintViolation::of)
              .toList();
    } catch (UnsupportedVersionException | InvalidRulesException e) {
      throw new UnprocessableMessageException(
          "Cannot lint snippet " + snippetId + ": " + e.getMessage(), e);
    }
    events.publish(LintFinished.TYPE, new LintFinished(snippetId, revision, violations));
    LOGGER.info(
        "snippet linted, snippetId={} revision={} violations={}",
        snippetId,
        revision,
        violations.size());
  }
}
