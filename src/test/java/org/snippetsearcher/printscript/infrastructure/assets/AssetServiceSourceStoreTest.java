package org.snippetsearcher.printscript.infrastructure.assets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withCreatedEntity;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServiceUnavailable;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Reader;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.MDC;
import org.snippetsearcher.printscript.core.storage.ContentKey;
import org.snippetsearcher.printscript.core.storage.SourceNotFoundException;
import org.snippetsearcher.printscript.core.storage.SourceUnavailableException;
import org.snippetsearcher.printscript.infrastructure.http.ServiceClientFactory;
import org.snippetsearcher.printscript.infrastructure.observability.CorrelationId;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class AssetServiceSourceStoreTest {

  private static final ContentKey KEY = new ContentKey("snippets", "4f2a");
  private static final ContentKey FORMATTED = new ContentKey("snippets", "4f2a.formatted.3");
  private static final String FORMATTED_URL =
      "http://asset-service.test/v1/asset/snippets/4f2a.formatted.3";

  @TempDir Path dir;

  /** How the adapter maps each answer of the asset service. */
  @Nested
  class Answers {

    private MockRestServiceServer server;
    private AssetServiceSourceStore store;

    @BeforeEach
    void setUp() {
      RestClient.Builder builder = RestClient.builder().baseUrl("http://asset-service.test");
      server = MockRestServiceServer.bindTo(builder).build();
      store = new AssetServiceSourceStore(builder.build());
    }

    @Test
    void readsTheBlobOfTheKey() throws IOException {
      server
          .expect(requestTo("http://asset-service.test/v1/asset/snippets/4f2a"))
          .andExpect(method(HttpMethod.GET))
          .andRespond(
              withSuccess(
                  "println(\"¡hola!\");".getBytes(StandardCharsets.UTF_8),
                  MediaType.APPLICATION_OCTET_STREAM));

      try (Reader reader = store.open(KEY)) {
        assertThat(readAll(reader)).isEqualTo("println(\"¡hola!\");");
      }
      server.verify();
    }

    @Test
    void aMissingBlobIsNotFound() {
      server
          .expect(requestTo("http://asset-service.test/v1/asset/snippets/4f2a"))
          .andRespond(withResourceNotFound());

      assertThatThrownBy(() -> store.open(KEY))
          .isInstanceOf(SourceNotFoundException.class)
          .hasMessageContaining("snippets/4f2a");
    }

    @Test
    void aServerErrorIsUnavailable() {
      server
          .expect(requestTo("http://asset-service.test/v1/asset/snippets/4f2a"))
          .andRespond(withServiceUnavailable());

      assertThatThrownBy(() -> store.open(KEY))
          .isInstanceOf(SourceUnavailableException.class)
          .hasMessageContaining("503");
    }

    @Test
    void aConnectionThatFailsIsUnavailable() {
      server
          .expect(requestTo("http://asset-service.test/v1/asset/snippets/4f2a"))
          .andRespond(withException(new SocketTimeoutException("Connect timed out")));

      assertThatThrownBy(() -> store.open(KEY)).isInstanceOf(SourceUnavailableException.class);
    }

    @Test
    void writesTheFileUnderTheKey() throws IOException {
      server
          .expect(requestTo(FORMATTED_URL))
          .andExpect(method(HttpMethod.PUT))
          .andExpect(header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_OCTET_STREAM_VALUE))
          .andExpect(content().bytes("println(\"¡hola!\");\n".getBytes(StandardCharsets.UTF_8)))
          .andRespond(withCreatedEntity(URI.create(FORMATTED_URL)));

      store.write(FORMATTED, file("println(\"¡hola!\");\n"));

      server.verify();
    }

    @Test
    void aWriteTheServerRejectsIsUnavailable() throws IOException {
      server.expect(requestTo(FORMATTED_URL)).andRespond(withServiceUnavailable());
      Path formatted = file("println(1);");

      assertThatThrownBy(() -> store.write(FORMATTED, formatted))
          .isInstanceOf(SourceUnavailableException.class)
          .hasMessageContaining("503")
          .hasMessageContaining("snippets/4f2a.formatted.3");
    }

    @Test
    void aWriteWhoseConnectionFailsIsUnavailable() throws IOException {
      server
          .expect(requestTo(FORMATTED_URL))
          .andRespond(withException(new SocketTimeoutException("Read timed out")));
      Path formatted = file("println(1);");

      assertThatThrownBy(() -> store.write(FORMATTED, formatted))
          .isInstanceOf(SourceUnavailableException.class);
    }
  }

  /** Against a real HTTP server: the timeouts and the headers that go on the wire. */
  @Nested
  class OverHttp {

    private HttpServer server;
    private final AtomicReference<String> correlationId = new AtomicReference<>();
    private final AtomicReference<String> written = new AtomicReference<>();
    private final AtomicReference<String> contentLength = new AtomicReference<>();

    @BeforeEach
    void start() throws IOException {
      server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
      server.createContext(
          "/v1/asset/snippets/",
          exchange -> {
            if ("PUT".equals(exchange.getRequestMethod())) {
              written.set(
                  new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
              contentLength.set(exchange.getRequestHeaders().getFirst("Content-Length"));
              exchange.sendResponseHeaders(201, -1);
              exchange.close();
              return;
            }
            correlationId.set(exchange.getRequestHeaders().getFirst(CorrelationId.HEADER));
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream body = exchange.getResponseBody()) {
              body.write("let x: number".getBytes(StandardCharsets.UTF_8));
              body.flush();
              if (exchange.getRequestURI().getPath().endsWith("/slow")) {
                sleep(Duration.ofSeconds(3));
              }
              body.write(" = 1;".getBytes(StandardCharsets.UTF_8));
            }
          });
      server.start();
    }

    @AfterEach
    void stop() {
      server.stop(0);
      MDC.clear();
    }

    @Test
    void forwardsTheCorrelationId() throws IOException {
      MDC.put(CorrelationId.MDC_KEY, "corr-27");

      try (Reader reader = store(Duration.ofSeconds(5)).open(new ContentKey("snippets", "fast"))) {
        assertThat(readAll(reader)).isEqualTo("let x: number = 1;");
      }
      assertThat(correlationId.get()).isEqualTo("corr-27");
    }

    @Test
    void aBodyThatStopsComingTimesOut() throws IOException {
      long start = System.nanoTime();

      try (Reader reader = store(Duration.ofMillis(300)).open(new ContentKey("snippets", "slow"))) {
        assertThatThrownBy(() -> readAll(reader)).isInstanceOf(SocketTimeoutException.class);
      }
      assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void writesTheWholeFileWithItsLength() throws IOException {
      String code = "let x: number = 1;\n".repeat(1000);

      store(Duration.ofSeconds(5)).write(new ContentKey("snippets", "big"), file(code));

      assertThat(written.get()).isEqualTo(code);
      assertThat(contentLength.get()).isEqualTo(String.valueOf(code.length()));
    }

    private AssetServiceSourceStore store(Duration readTimeout) {
      return new AssetServiceSourceStore(
          new ServiceClientFactory(RestClient.builder()),
          new AssetServiceProperties(
              "http://localhost:" + server.getAddress().getPort(),
              Duration.ofSeconds(1),
              readTimeout));
    }
  }

  private Path file(String text) throws IOException {
    return Files.writeString(Files.createTempFile(dir, "formatted", ".ps"), text);
  }

  private static String readAll(Reader reader) throws IOException {
    StringBuilder text = new StringBuilder();
    char[] buffer = new char[16];
    for (int read = reader.read(buffer); read >= 0; read = reader.read(buffer)) {
      text.append(buffer, 0, read);
    }
    return text.toString();
  }

  private static void sleep(Duration duration) {
    try {
      Thread.sleep(duration);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
