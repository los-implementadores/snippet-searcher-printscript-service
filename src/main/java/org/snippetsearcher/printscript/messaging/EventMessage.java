package org.snippetsearcher.printscript.messaging;

import java.util.HashMap;
import java.util.Map;

/**
 * One entry of a stream. Every entry has the same four fields, whatever its type:
 *
 * <ul>
 *   <li>{@code id}: unique per message. A message sent twice keeps its id, so it is processed once
 *   <li>{@code type}: what happened or what is asked, e.g. {@code snippet-saved}
 *   <li>{@code correlationId}: follows one flow across services, for the logs
 *   <li>{@code payload}: the data, as JSON
 * </ul>
 */
public record EventMessage(String id, String type, String correlationId, String payload) {

  static final String ID = "id";
  static final String TYPE = "type";
  static final String CORRELATION_ID = "correlationId";
  static final String PAYLOAD = "payload";

  /**
   * Reads a stream entry. An entry without an id falls back to its stream entry id, which still
   * deduplicates redeliveries of that same entry.
   */
  static EventMessage fromFields(Map<?, ?> fields, String entryId) {
    String id = text(fields, ID);
    return new EventMessage(
        id == null ? entryId : id,
        text(fields, TYPE),
        text(fields, CORRELATION_ID),
        text(fields, PAYLOAD));
  }

  Map<String, String> toFields() {
    Map<String, String> fields = new HashMap<>();
    fields.put(ID, id);
    fields.put(TYPE, type);
    fields.put(PAYLOAD, payload);
    if (correlationId != null) {
      fields.put(CORRELATION_ID, correlationId);
    }
    return fields;
  }

  private static String text(Map<?, ?> fields, String name) {
    Object value = fields.get(name);
    return value == null ? null : value.toString();
  }
}
