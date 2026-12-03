package org.snippetsearcher.printscript.feature.linting;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snippetsearcher.printscript.core.language.InvalidRulesException;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.language.UnsupportedVersionException;
import org.snippetsearcher.printscript.core.rules.RulesService;
import org.snippetsearcher.printscript.core.storage.ContentKey;
import org.snippetsearcher.printscript.core.storage.SourceNotFoundException;
import org.snippetsearcher.printscript.core.storage.SourceStore;
import org.snippetsearcher.printscript.feature.linting.messaging.LintFinished;
import org.snippetsearcher.printscript.messaging.EventPublisher;
import org.snippetsearcher.printscript.messaging.UnprocessableMessageException;
import org.springframework.stereotype.Service;

/**
 * Lints a snippet with its owner's rules and publishes the result as {@code lint-finished}.
 *
 * <p>The code is read from the asset service by its {@code contentKey} (claim check), as a stream.
 * While snippets still sends the code in the event, an event without key uses its {@code content}.
 *
 * <p>A snippet that does not compile is a result too: its {@code lint-finished} has the error as
 * its only violation, and it is not retried. An unknown version or rules the engine rejects can't
 * be fixed by retrying either, so the message goes to the dead letter stream. A snippet whose code
 * is gone (deleted after the event) is skipped: there is nothing to lint and nobody to answer. If
 * the asset service fails, the exception reaches the consumer and the message is retried.
 */
@Service
public class SnippetLinter {

  private static final Logger LOGGER = LoggerFactory.getLogger(SnippetLinter.class);

  private final LanguageEngine engine;
  private final RulesService rules;
  private final SourceStore sources;
  private final EventPublisher events;

  public SnippetLinter(
      LanguageEngine engine, RulesService rules, SourceStore sources, EventPublisher events) {
    this.engine = engine;
    this.rules = rules;
    this.sources = sources;
    this.events = events;
  }

  /**
   * Runs inside the dispatcher's transaction, so the result is published only if it commits.
   *
   * @param contentKey where the code is; if {@code null}, {@code content} is the code
   */
  public void lint(
      String snippetId,
      String ownerId,
      String version,
      ContentKey contentKey,
      String content,
      long revision) {
    List<LintFinished.LintViolation> violations;
    try (Reader source = open(contentKey, content)) {
      violations =
          engine.lint(source, version, rules.lintConfig(ownerId)).stream()
              .map(LintFinished.LintViolation::of)
              .toList();
    } catch (SourceNotFoundException e) {
      LOGGER.warn(
          "snippet skipped, its code is gone: snippetId={} revision={} ({})",
          snippetId,
          revision,
          e.getMessage());
      return;
    } catch (UnsupportedVersionException | InvalidRulesException e) {
      throw new UnprocessableMessageException(
          "Cannot lint snippet " + snippetId + ": " + e.getMessage(), e);
    } catch (IOException e) {
      throw new UncheckedIOException("Could not close the code of snippet " + snippetId, e);
    }
    events.publish(LintFinished.TYPE, new LintFinished(snippetId, revision, violations));
    LOGGER.info(
        "snippet linted, snippetId={} revision={} violations={}",
        snippetId,
        revision,
        violations.size());
  }

  private Reader open(ContentKey contentKey, String content) {
    return contentKey != null ? sources.open(contentKey) : new StringReader(content);
  }
}
