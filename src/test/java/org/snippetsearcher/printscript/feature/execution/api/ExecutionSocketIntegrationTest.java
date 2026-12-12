package org.snippetsearcher.printscript.feature.execution.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Instant;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/** {@code /run} over a real socket, with the real PrintScript engine behind it (US 10). */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "execution.input-timeout=2s")
@ActiveProfiles("test")
class ExecutionSocketIntegrationTest {

  private static final String ASKS_FOR_A_NUMBER =
      "const n: number = readInput(\\\"N?\\\");\\nprintln(n * 2);\\n";

  @LocalServerPort private int port;

  @MockitoBean private JwtDecoder jwtDecoder;

  @BeforeEach
  void acceptsTheTestToken() {
    Jwt jwt =
        Jwt.withTokenValue("token")
            .header("alg", "none")
            .subject("auth0|ana")
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(60))
            .build();
    when(jwtDecoder.decode(anyString())).thenReturn(jwt);
  }

  @Test
  void runsTheSnippetAskingForTheInputs() throws Exception {
    Client client = connect("token");

    client.send(
        "{\"type\": \"start\", \"version\": \"1.1\", \"content\": \"" + ASKS_FOR_A_NUMBER + "\"}");

    assertThat(client.next()).isEqualTo("{\"type\":\"output\",\"line\":\"N?\"}");
    assertThat(client.next()).isEqualTo("{\"type\":\"input-requested\",\"prompt\":\"N?\"}");
    client.send("{\"type\": \"input\", \"value\": \"4\"}");
    assertThat(client.next()).isEqualTo("{\"type\":\"output\",\"line\":\"8\"}");
    assertThat(client.next()).isEqualTo("{\"type\":\"finished\",\"result\":\"success\"}");
    assertThat(client.closed()).isEqualTo(CloseStatus.NORMAL);
  }

  @Test
  void finishesWithTheErrorOfTheSnippet() throws Exception {
    Client client = connect("token");

    client.send("{\"type\": \"start\", \"version\": \"1.1\", \"content\": \"let x: number = ;\"}");

    assertThat(client.next())
        .startsWith(
            "{\"type\":\"finished\",\"result\":\"error\",\"error\":{\"rule\":\"syntax-error\"");
  }

  @Test
  void finishesWhenTheUserDoesNotTypeTheInput() throws Exception {
    Client client = connect("token");

    client.send(
        "{\"type\": \"start\", \"version\": \"1.1\", \"content\": \"" + ASKS_FOR_A_NUMBER + "\"}");

    client.next();
    client.next();
    assertThat(client.next())
        .startsWith(
            "{\"type\":\"finished\",\"result\":\"error\",\"error\":{\"rule\":\"input-timeout\"");
  }

  @Test
  void rejectsAnInputBeforeStart() throws Exception {
    Client client = connect("token");

    client.send("{\"type\": \"input\", \"value\": \"4\"}");

    assertThat(client.closed().getCode()).isEqualTo(CloseStatus.BAD_DATA.getCode());
  }

  @Test
  void rejectsAnUnknownVersion() throws Exception {
    Client client = connect("token");

    client.send("{\"type\": \"start\", \"version\": \"9.9\", \"content\": \"println(1);\"}");

    assertThat(client.closed().getCode()).isEqualTo(CloseStatus.BAD_DATA.getCode());
  }

  @Test
  void theHandshakeNeedsAToken() {
    assertThatThrownBy(() -> connect(null)).isInstanceOf(ExecutionException.class);
  }

  private Client connect(String token) throws Exception {
    WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
    if (token != null) {
      headers.set(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }
    Client client = new Client();
    CompletableFuture<WebSocketSession> session =
        new StandardWebSocketClient()
            .execute(client, headers, URI.create("ws://localhost:" + port + "/run"));
    client.session = session.get(5, TimeUnit.SECONDS);
    return client;
  }

  /** Keeps what the server sends, and how it closed the socket. */
  private static final class Client extends TextWebSocketHandler {

    private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
    private final CompletableFuture<CloseStatus> closed = new CompletableFuture<>();
    private WebSocketSession session;

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
      messages.add(message.getPayload());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
      closed.complete(status);
    }

    void send(String message) throws Exception {
      session.sendMessage(new TextMessage(message));
    }

    String next() throws InterruptedException {
      String message = messages.poll(5, TimeUnit.SECONDS);
      assertThat(message).as("a message within 5 s").isNotNull();
      return message;
    }

    CloseStatus closed() throws Exception {
      return closed.get(5, TimeUnit.SECONDS);
    }
  }
}
