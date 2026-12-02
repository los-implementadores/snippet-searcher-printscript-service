package org.snippetsearcher.printscript.infrastructure.http;

import java.time.Duration;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Builds the {@link RestClient}s used to call other Snippet Searcher services. They forward the
 * caller's JWT, so the next service authorizes the same user, and the correlation id, so both
 * services' logs share it.
 *
 * <p>For third-party APIs (Auth0's Management API, for example) inject a plain {@code
 * RestClient.Builder} instead: the user's token must not leave the platform.
 */
@Component
public class ServiceClientFactory {

  private final RestClient.Builder builder;

  public ServiceClientFactory(RestClient.Builder builder) {
    this.builder = builder;
  }

  public RestClient create(String baseUrl) {
    return builder
        .clone()
        .baseUrl(baseUrl)
        .requestInterceptor(new ContextPropagationInterceptor())
        .build();
  }

  /**
   * Like {@link #create(String)}, with its own timeouts instead of {@code spring.http.clients}.
   *
   * <p>Uses {@code HttpURLConnection}, whose read timeout applies to every read of the body: a
   * response read as a stream can't hang halfway. The JDK client's applies only until the headers
   * arrive.
   */
  public RestClient create(String baseUrl, Duration connectTimeout, Duration readTimeout) {
    return builder
        .clone()
        .requestFactory(
            ClientHttpRequestFactoryBuilder.simple()
                .build(HttpClientSettings.defaults().withTimeouts(connectTimeout, readTimeout)))
        .baseUrl(baseUrl)
        .requestInterceptor(new ContextPropagationInterceptor())
        .build();
  }
}
