package org.snippetsearcher.printscript.feature.execution.api;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.snippetsearcher.printscript.core.language.ExecutionListener;
import org.snippetsearcher.printscript.core.language.ExecutionResult;
import org.snippetsearcher.printscript.core.language.InteractiveRun;
import org.snippetsearcher.printscript.core.language.LanguageEngine;
import org.snippetsearcher.printscript.core.language.UnsupportedVersionException;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * One interactive run per socket (see {@link ExecutionMessages}). Closing the socket cancels the
 * run, so a user who leaves does not keep a snippet waiting for an input.
 *
 * <p>A message that does not follow the protocol (bad JSON, {@code input} before {@code start}, a
 * second {@code start}, an unknown version) closes the socket with {@link CloseStatus#BAD_DATA} and
 * the reason.
 */
@Component
public class ExecutionSocketHandler extends TextWebSocketHandler {

  private static final Logger LOG = LoggerFactory.getLogger(ExecutionSocketHandler.class);

  /** Sending takes longer than this only if the client stopped reading: the socket is closed. */
  private static final int SEND_TIME_LIMIT_MS = 10_000;

  private static final int BUFFER_SIZE_LIMIT = 512 * 1024;

  /** A {@code start} message carries the whole snippet. */
  private static final int MAX_MESSAGE_BYTES = 512 * 1024;

  private final LanguageEngine engine;
  private final ObjectMapper json;
  private final Map<String, InteractiveRun> runs = new ConcurrentHashMap<>();

  public ExecutionSocketHandler(LanguageEngine engine, ObjectMapper json) {
    this.engine = engine;
    this.json = json;
  }

  @Override
  public void afterConnectionEstablished(WebSocketSession session) {
    session.setTextMessageSizeLimit(MAX_MESSAGE_BYTES);
  }

  @Override
  protected void handleTextMessage(WebSocketSession session, TextMessage message)
      throws IOException {
    try (SocketLogContext.Scope ignored = SocketLogContext.open(session)) {
      handle(session, message);
    }
  }

  private void handle(WebSocketSession session, TextMessage message) throws IOException {
    ExecutionMessages.Inbound inbound;
    try {
      inbound = json.readValue(message.getPayload(), ExecutionMessages.Inbound.class);
    } catch (JacksonException e) {
      reject(session, "Malformed message");
      return;
    }
    InteractiveRun run = runs.get(session.getId());
    if (ExecutionMessages.START.equals(inbound.type()) && run == null) {
      start(session, inbound);
    } else if (ExecutionMessages.INPUT.equals(inbound.type()) && run != null) {
      run.input(inbound.value() == null ? "" : inbound.value());
    } else {
      reject(session, "Unexpected message: " + inbound.type());
    }
  }

  @Override
  public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
    InteractiveRun run = runs.remove(session.getId());
    if (run != null) {
      run.cancel();
    }
  }

  private void start(WebSocketSession session, ExecutionMessages.Inbound start) throws IOException {
    if (start.content() == null || start.version() == null) {
      reject(session, "start needs content and version");
      return;
    }
    WebSocketSession sender =
        new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, BUFFER_SIZE_LIMIT);
    Listener listener = new Listener(sender);
    try {
      InteractiveRun run = engine.start(start.content(), start.version(), start.env(), listener);
      runs.put(session.getId(), run);
      // A run that finished before the put (a syntax error, say) already left: do not keep it
      if (listener.finished) {
        runs.remove(session.getId(), run);
      }
      LOG.info("interactive run started, version={}", start.version());
    } catch (UnsupportedVersionException e) {
      reject(session, e.getMessage());
    }
  }

  private static void reject(WebSocketSession session, String reason) throws IOException {
    LOG.warn("interactive run rejected: {}", reason);
    session.close(CloseStatus.BAD_DATA.withReason(reason));
  }

  /** Turns what the run does into messages. Never called twice at once (ExecutionListener). */
  private final class Listener implements ExecutionListener {

    private final WebSocketSession session;
    private volatile boolean finished;

    Listener(WebSocketSession session) {
      this.session = session;
    }

    @Override
    public void onOutput(String line) {
      send(new ExecutionMessages.Output(line));
    }

    @Override
    public void onInputRequested(String prompt) {
      send(new ExecutionMessages.InputRequested(prompt));
    }

    @Override
    public void onFinished(ExecutionResult result) {
      finished = true;
      runs.remove(session.getId());
      ExecutionMessages.Finished message =
          ExecutionMessages.Finished.of(result.succeeded() ? null : result.errors().getFirst());
      try (SocketLogContext.Scope ignored = SocketLogContext.open(session)) {
        LOG.info(
            "interactive run finished, result={}, outputs={}{}",
            message.result(),
            result.outputs().size(),
            result.succeeded() ? "" : ", error=" + message.error().rule());
      }
      send(message);
      try {
        session.close(CloseStatus.NORMAL);
      } catch (IOException e) {
        LOG.debug("closing the socket of a finished run failed", e);
      }
    }

    private void send(Object message) {
      if (!session.isOpen()) {
        return;
      }
      try {
        session.sendMessage(new TextMessage(json.writeValueAsString(message)));
      } catch (IOException | IllegalStateException e) {
        LOG.debug("sending to a closed socket failed", e);
      }
    }
  }
}
