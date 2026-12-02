package org.snippetsearcher.printscript.infrastructure.assets;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The course's asset service, where the snippets service keeps each snippet's code.
 *
 * @param url base URL, without {@code /v1/asset}
 * @param connectTimeout how long to wait to connect
 * @param readTimeout how long to wait for each read: the headers and every chunk of the body
 */
@ConfigurationProperties("asset-service")
public record AssetServiceProperties(
    String url,
    @DefaultValue("2s") Duration connectTimeout,
    @DefaultValue("10s") Duration readTimeout) {}
