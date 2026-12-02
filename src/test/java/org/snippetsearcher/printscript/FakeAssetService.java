package org.snippetsearcher.printscript;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A local HTTP stand-in for the course's asset service, for the end to end tests: {@code GET} and
 * {@code PUT /v1/asset/{container}/{key}} on one container. A key answers its code, or a status
 * without body; a {@code PUT} stores the body and answers 201.
 */
public final class FakeAssetService {

  private final String container;
  private final HttpServer server;
  private final Map<String, Object> blobs = new ConcurrentHashMap<>();

  private FakeAssetService(String container) {
    this.container = container;
    try {
      server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    server.createContext("/v1/asset/" + container + "/", this::answer);
    server.start();
  }

  /** Started on a free port; it lives until the JVM exits. */
  public static FakeAssetService start(String container) {
    return new FakeAssetService(container);
  }

  /** Base URL, for {@code asset-service.url}. */
  public String url() {
    return "http://localhost:" + server.getAddress().getPort();
  }

  public String container() {
    return container;
  }

  /** {@code GET} of the key answers this code. */
  public void store(String key, String code) {
    blobs.put(key, code);
  }

  /** {@code GET} and {@code PUT} of the key answer this status, without body. */
  public void fail(String key, int status) {
    blobs.put(key, status);
  }

  /** What is stored under the key, written by a test or by a {@code PUT}; null if nothing. */
  public String stored(String key) {
    return blobs.get(key) instanceof String code ? code : null;
  }

  private void answer(HttpExchange exchange) throws IOException {
    String path = exchange.getRequestURI().getPath();
    String key = path.substring(path.lastIndexOf('/') + 1);
    Object blob = blobs.get(key);
    if (blob instanceof Integer status) {
      exchange.sendResponseHeaders(status, -1);
    } else if ("PUT".equals(exchange.getRequestMethod())) {
      blobs.put(key, new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      exchange.sendResponseHeaders(201, -1);
    } else if (blob instanceof String code) {
      byte[] body = code.getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(200, body.length);
      exchange.getResponseBody().write(body);
    } else {
      exchange.sendResponseHeaders(404, -1);
    }
    exchange.close();
  }
}
