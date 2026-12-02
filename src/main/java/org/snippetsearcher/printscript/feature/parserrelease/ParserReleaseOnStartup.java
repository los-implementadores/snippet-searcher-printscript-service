package org.snippetsearcher.printscript.feature.parserrelease;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.messaging.EventProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Announces the engine version when the service starts: the first start with a new PrintScript
 * publishes {@code parser-released}, later ones (and other replicas) do nothing.
 *
 * <p>If it fails (the database is down), the exception stops the start: the container restarts and
 * tries again, so a version is never left unannounced. Off in the tests, whose engine is often a
 * mock with no version ({@code parser-release.enabled}).
 */
@Component
@ConditionalOnProperty(name = "parser-release.enabled", havingValue = "true", matchIfMissing = true)
public class ParserReleaseOnStartup {

  private static final Logger LOGGER = LoggerFactory.getLogger(ParserReleaseOnStartup.class);

  private final ParserReleases releases;
  private final LanguageEngine engine;
  private final EventProperties properties;

  public ParserReleaseOnStartup(
      ParserReleases releases, LanguageEngine engine, EventProperties properties) {
    this.releases = releases;
    this.engine = engine;
    this.properties = properties;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void announce() {
    String language = properties.language();
    String version = engine.engineVersion();
    if (releases.announce(language, version)) {
      LOGGER.info("New {} engine {}: published {}", language, version, ParserReleased.TYPE);
    } else {
      LOGGER.debug("{} engine {} was already announced", language, version);
    }
  }
}
