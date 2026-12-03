package org.snippetsearcher.printscript.feature.parserrelease;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.snippetsearcher.printscript.messaging.EventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Remembers which engine versions were already announced ({@code parser_release}) and publishes
 * {@code parser-released} for a new one.
 */
@Service
public class ParserReleases {

  private final JdbcTemplate jdbc;
  private final EventPublisher events;

  public ParserReleases(JdbcTemplate jdbc, EventPublisher events) {
    this.jdbc = jdbc;
    this.events = events;
  }

  /**
   * Stores the version and, only if it was not stored yet, publishes {@code parser-released}, in
   * one transaction. With several replicas starting at once, the primary key lets one {@code
   * INSERT} through and the others do nothing (on PostgreSQL they wait for the first to commit), so
   * the event goes out once. If publishing fails, the row is rolled back too, and the next start
   * tries again.
   *
   * @return whether this call announced the version
   */
  @Transactional
  public boolean announce(String language, String version) {
    int inserted =
        jdbc.update(
            "INSERT INTO parser_release (language, version, released_at) VALUES (?, ?, ?)"
                + " ON CONFLICT DO NOTHING",
            language,
            version,
            OffsetDateTime.now(ZoneOffset.UTC));
    if (inserted == 0) {
      return false;
    }
    events.publish(ParserReleased.TYPE, new ParserReleased(language, version));
    return true;
  }
}
