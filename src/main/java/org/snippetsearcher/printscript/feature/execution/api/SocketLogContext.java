package org.snippetsearcher.printscript.feature.execution.api;

import java.util.Map;
import org.slf4j.MDC;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * Keeps the log context of the handshake (the correlation id and the user that the filters put in
 * the MDC) for the whole socket. The messages and the run are handled on other threads, where the
 * MDC is empty: {@link #open} puts it back, so their log lines join the request that opened the
 * socket.
 */
final class SocketLogContext implements HandshakeInterceptor {

  private static final String ATTRIBUTE = SocketLogContext.class.getName();

  @Override
  public boolean beforeHandshake(
      ServerHttpRequest request,
      ServerHttpResponse response,
      WebSocketHandler handler,
      Map<String, Object> attributes) {
    Map<String, String> context = MDC.getCopyOfContextMap();
    if (context != null) {
      attributes.put(ATTRIBUTE, context);
    }
    return true;
  }

  @Override
  public void afterHandshake(
      ServerHttpRequest request,
      ServerHttpResponse response,
      WebSocketHandler handler,
      Exception exception) {
    // nothing to do
  }

  /** Puts the socket's log context in the MDC until {@link Scope#close()}. */
  @SuppressWarnings("unchecked")
  static Scope open(WebSocketSession session) {
    Map<String, String> previous = MDC.getCopyOfContextMap();
    Object context = session.getAttributes().get(ATTRIBUTE);
    if (context instanceof Map<?, ?> map) {
      MDC.setContextMap((Map<String, String>) map);
    }
    return () -> {
      if (previous == null) {
        MDC.clear();
      } else {
        MDC.setContextMap(previous);
      }
    };
  }

  /** {@link AutoCloseable} without checked exceptions. */
  interface Scope extends AutoCloseable {
    @Override
    void close();
  }
}
