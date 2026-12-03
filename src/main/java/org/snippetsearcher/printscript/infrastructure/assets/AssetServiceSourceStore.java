package org.snippetsearcher.printscript.infrastructure.assets;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.snippetsearcher.printscript.core.storage.ContentKey;
import org.snippetsearcher.printscript.core.storage.SourceNotFoundException;
import org.snippetsearcher.printscript.core.storage.SourceStore;
import org.snippetsearcher.printscript.core.storage.SourceUnavailableException;
import org.snippetsearcher.printscript.infrastructure.http.ServiceClientFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * {@link SourceStore} backed by the course's asset service: {@code GET /v1/asset/{container}/{key}}
 * to read and {@code PUT} to the same path to write (it answers 201). Bodies are not buffered: the
 * reader returned reads it from the connection as the lexer asks for it, and closing the reader
 * closes the connection; a write sends the file as it reads it.
 *
 * <p>The client forwards the correlation id ({@link ServiceClientFactory}), so the asset service's
 * logs share it.
 */
@Component
class AssetServiceSourceStore implements SourceStore {

  private static final String PATH = "/v1/asset/{container}/{key}";

  private final RestClient client;

  @Autowired
  AssetServiceSourceStore(ServiceClientFactory clients, AssetServiceProperties properties) {
    this(clients.create(properties.url(), properties.connectTimeout(), properties.readTimeout()));
  }

  AssetServiceSourceStore(RestClient client) {
    this.client = client;
  }

  @Override
  public Reader open(ContentKey key) {
    ClientHttpResponse response = get(key);
    try {
      HttpStatusCode status = response.getStatusCode();
      if (status.isSameCodeAs(HttpStatus.NOT_FOUND)) {
        response.close();
        throw new SourceNotFoundException(key);
      }
      if (!status.is2xxSuccessful()) {
        response.close();
        throw new SourceUnavailableException(
            "Asset service answered " + status.value() + " for " + describe(key));
      }
      return new InputStreamReader(new ResponseBody(response), StandardCharsets.UTF_8);
    } catch (IOException e) {
      response.close();
      throw new SourceUnavailableException("Could not read " + describe(key), e);
    }
  }

  @Override
  public void write(ContentKey key, Path content) {
    HttpStatusCode status;
    try {
      status =
          client
              .put()
              .uri(PATH, key.container(), key.key())
              .contentType(MediaType.APPLICATION_OCTET_STREAM)
              .body(new FileSystemResource(content))
              .exchange((request, response) -> response.getStatusCode());
    } catch (RestClientException e) {
      throw new SourceUnavailableException("Could not write " + describe(key), e);
    }
    if (!status.is2xxSuccessful()) {
      throw new SourceUnavailableException(
          "Asset service answered " + status.value() + " writing " + describe(key));
    }
  }

  /** Without closing the response: the caller reads the body after this returns. */
  private ClientHttpResponse get(ContentKey key) {
    try {
      return client
          .get()
          .uri(PATH, key.container(), key.key())
          .exchange((request, response) -> response, false);
    } catch (RestClientException e) {
      throw new SourceUnavailableException(
          "Could not reach the asset service for " + describe(key), e);
    }
  }

  private static String describe(ContentKey key) {
    return key.container() + "/" + key.key();
  }

  /** The response's body, which releases the connection when it is closed. */
  private static final class ResponseBody extends FilterInputStream {

    private final ClientHttpResponse response;

    ResponseBody(ClientHttpResponse response) throws IOException {
      super(response.getBody());
      this.response = response;
    }

    @Override
    public void close() {
      response.close();
    }
  }
}
