package org.snippetsearcher.printscript.feature.execution.api;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * {@code /run}: the WebSocket of an interactive run (US 10). The handshake is an HTTP {@code GET}
 * and goes through {@code SecurityConfig} like any other request, so it needs the bearer JWT. Only
 * the snippets service connects here, forwarding its user's token: the browser talks to the
 * snippets service, which checks that the user may read the snippet.
 *
 * <p>{@link SocketLogContext} keeps the correlation id and the user of the handshake for the log
 * lines of the whole run.
 */
@Configuration
@EnableWebSocket
public class ExecutionSocketConfig implements WebSocketConfigurer {

  private final ExecutionSocketHandler handler;

  public ExecutionSocketConfig(ExecutionSocketHandler handler) {
    this.handler = handler;
  }

  @Override
  public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
    registry.addHandler(handler, "/run").addInterceptors(new SocketLogContext());
  }
}
