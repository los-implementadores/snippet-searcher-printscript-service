package org.snippetsearcher.printscript.feature.formatting;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snippetsearcher.printscript.core.language.InvalidRulesException;
import org.snippetsearcher.printscript.core.language.InvalidSnippetException;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.language.UnsupportedVersionException;
import org.snippetsearcher.printscript.core.rules.RulesService;
import org.snippetsearcher.printscript.core.storage.ContentKey;
import org.snippetsearcher.printscript.core.storage.SourceNotFoundException;
import org.snippetsearcher.printscript.core.storage.SourceStore;
import org.snippetsearcher.printscript.feature.formatting.messaging.FormatFinished;
import org.snippetsearcher.printscript.messaging.EventPublisher;
import org.snippetsearcher.printscript.messaging.UnprocessableMessageException;
import org.springframework.stereotype.Service;

/**
 * Formats a snippet with its owner's formatting rules, writes the result in the asset service under
 * the {@code formattedKey} snippets sent, and publishes {@code format-finished} with that same key.
 *
 * <p>The code is read by its {@code contentKey} (claim check), as a stream. The formatted code goes
 * to a temporary file first and is uploaded only once the snippet is fully formatted, so a snippet
 * that turns out not to parse halfway never leaves half a file in the bucket, and neither the code
 * nor its formatted version is ever whole in memory. While snippets still sends the code in the
 * event, an event without {@code contentKey} uses its {@code content}, and one without {@code
 * formattedKey} gets the formatted code back in the event, as before the claim check.
 *
 * <p>A snippet that does not parse can't be formatted: nothing is published, and it is not retried.
 * An unknown version or rules the engine rejects can't be fixed by retrying either, so the message
 * goes to the dead letter stream. A snippet whose code is gone (deleted after the event) is
 * skipped. If the asset service fails, reading or writing, the exception reaches the consumer and
 * the message is retried.
 */
@Service
public class SnippetFormatter {

  private static final Logger LOGGER = LoggerFactory.getLogger(SnippetFormatter.class);

  private final LanguageEngine engine;
  private final RulesService rules;
  private final SourceStore sources;
  private final EventPublisher events;

  public SnippetFormatter(
      LanguageEngine engine, RulesService rules, SourceStore sources, EventPublisher events) {
    this.engine = engine;
    this.rules = rules;
    this.sources = sources;
    this.events = events;
  }

  /**
   * What to format and where to leave it.
   *
   * @param contentKey where the code is; if {@code null}, {@code content} is the code
   * @param formattedKey where to write the result; if {@code null}, it goes in the event
   */
  public record Request(
      String snippetId,
      String ownerId,
      String version,
      ContentKey contentKey,
      String content,
      ContentKey formattedKey,
      long revision) {}

  /** Runs inside the dispatcher's transaction, so the result is published only if it commits. */
  public void format(Request request) {
    try {
      if (request.formattedKey() == null) {
        formatIntoTheEvent(request);
      } else {
        formatIntoTheBucket(request);
      }
    } catch (SourceNotFoundException e) {
      LOGGER.warn(
          "snippet skipped, its code is gone: snippetId={} revision={} ({})",
          request.snippetId(),
          request.revision(),
          e.getMessage());
    } catch (InvalidSnippetException e) {
      LOGGER.warn(
          "snippet not formatted, it does not parse: snippetId={} revision={} line={} ({})",
          request.snippetId(),
          request.revision(),
          e.getViolation().line(),
          e.getMessage());
    } catch (UnsupportedVersionException | InvalidRulesException e) {
      throw new UnprocessableMessageException(
          "Cannot format snippet " + request.snippetId() + ": " + e.getMessage(), e);
    }
  }

  private void formatIntoTheBucket(Request request) {
    Path formatted = createTempFile(request);
    try {
      try (Reader source = open(request);
          Writer target = Files.newBufferedWriter(formatted, StandardCharsets.UTF_8)) {
        engine.format(source, request.version(), rulesOf(request), target);
      } catch (IOException e) {
        throw new UncheckedIOException(
            "Could not format snippet " + request.snippetId() + " into a temporary file", e);
      }
      sources.write(request.formattedKey(), formatted);
    } finally {
      delete(formatted);
    }
    events.publish(
        FormatFinished.TYPE,
        new FormatFinished(request.snippetId(), request.revision(), request.formattedKey()));
    LOGGER.info(
        "snippet formatted, snippetId={} revision={} formattedKey={}/{}",
        request.snippetId(),
        request.revision(),
        request.formattedKey().container(),
        request.formattedKey().key());
  }

  private void formatIntoTheEvent(Request request) {
    StringWriter formatted = new StringWriter();
    try (Reader source = open(request)) {
      engine.format(source, request.version(), rulesOf(request), formatted);
    } catch (IOException e) {
      throw new UncheckedIOException(
          "Could not close the code of snippet " + request.snippetId(), e);
    }
    events.publish(
        FormatFinished.TYPE,
        new FormatFinished.WithContent(
            request.snippetId(), request.revision(), formatted.toString()));
    LOGGER.info(
        "snippet formatted, snippetId={} revision={} (in the event)",
        request.snippetId(),
        request.revision());
  }

  private Map<String, Object> rulesOf(Request request) {
    return rules.formatConfig(request.ownerId());
  }

  private Reader open(Request request) {
    return request.contentKey() != null
        ? sources.open(request.contentKey())
        : new StringReader(request.content());
  }

  private static Path createTempFile(Request request) {
    try {
      return Files.createTempFile("formatted-", ".ps");
    } catch (IOException e) {
      throw new UncheckedIOException(
          "Could not create a temporary file for snippet " + request.snippetId(), e);
    }
  }

  private static void delete(Path file) {
    try {
      Files.deleteIfExists(file);
    } catch (IOException e) {
      LOGGER.warn("Could not delete the temporary file {}", file, e);
    }
  }
}
