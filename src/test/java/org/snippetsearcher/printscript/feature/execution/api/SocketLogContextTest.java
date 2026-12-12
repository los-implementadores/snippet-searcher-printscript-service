package org.snippetsearcher.printscript.feature.execution.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.web.socket.WebSocketSession;

class SocketLogContextTest {

  private final SocketLogContext interceptor = new SocketLogContext();

  @AfterEach
  void clearMdc() {
    MDC.clear();
  }

  @Test
  void theSocketKeepsTheLogContextOfItsHandshake() {
    Map<String, Object> attributes = new HashMap<>();
    MDC.put("correlationId", "abc-123");
    MDC.put("userId", "auth0|ana");
    interceptor.beforeHandshake(null, null, null, attributes);
    MDC.clear();
    WebSocketSession session = mock(WebSocketSession.class);
    when(session.getAttributes()).thenReturn(attributes);

    try (SocketLogContext.Scope ignored = SocketLogContext.open(session)) {
      assertThat(MDC.get("correlationId")).isEqualTo("abc-123");
      assertThat(MDC.get("userId")).isEqualTo("auth0|ana");
    }

    assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
  }

  @Test
  void restoresWhatTheThreadHadBefore() {
    WebSocketSession session = mock(WebSocketSession.class);
    when(session.getAttributes()).thenReturn(Map.of());
    MDC.put("correlationId", "of-the-thread");

    try (SocketLogContext.Scope ignored = SocketLogContext.open(session)) {
      assertThat(MDC.get("correlationId")).isEqualTo("of-the-thread");
    }

    assertThat(MDC.get("correlationId")).isEqualTo("of-the-thread");
  }
}
