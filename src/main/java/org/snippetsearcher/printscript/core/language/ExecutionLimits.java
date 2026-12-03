package org.snippetsearcher.printscript.core.language;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How far a run may go, so that one snippet cannot take the service. A run that goes past either
 * limit stops and fails with {@link LanguageEngine#TIMEOUT} or {@link LanguageEngine#OUTPUT_LIMIT}.
 *
 * @param timeout how long a run may take; 5 seconds if not set
 * @param maxOutputs how many lines a run may print, prompts included; 1000 if not set
 */
@ConfigurationProperties("execution")
public record ExecutionLimits(Duration timeout, Integer maxOutputs) {

  public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);

  public static final int DEFAULT_MAX_OUTPUTS = 1000;

  public ExecutionLimits {
    timeout = timeout == null ? DEFAULT_TIMEOUT : timeout;
    maxOutputs = maxOutputs == null ? DEFAULT_MAX_OUTPUTS : maxOutputs;
    if (timeout.isNegative() || timeout.isZero()) {
      throw new IllegalArgumentException("execution.timeout must be positive");
    }
    if (maxOutputs < 1) {
      throw new IllegalArgumentException("execution.max-outputs must be at least 1");
    }
  }

  /** The defaults. */
  public static ExecutionLimits defaults() {
    return new ExecutionLimits(null, null);
  }
}
