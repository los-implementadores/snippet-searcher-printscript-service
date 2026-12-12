package org.snippetsearcher.printscript.feature.execution.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;
import org.snippetsearcher.printscript.core.language.Violation;

/**
 * The messages of {@code /run}, as JSON with a {@code type}.
 *
 * <pre>
 * client -> {"type": "start", "content": "...", "version": "1.1", "env": {}}   first and only once
 * client -> {"type": "input", "value": "4"}
 * server -> {"type": "output", "line": "N?"}
 * server -> {"type": "input-requested", "prompt": "N?"}
 * server -> {"type": "finished", "result": "success" | "error", "error": {rule, message, line, column}}
 * </pre>
 *
 * <p>After {@code finished} the server closes the socket. The rules of {@code error} are those of
 * {@code LanguageEngine}: {@code syntax-error}, {@code runtime-error}, {@code timeout}, {@code
 * output-limit}, {@code input-timeout}...
 */
final class ExecutionMessages {

  static final String START = "start";
  static final String INPUT = "input";

  private ExecutionMessages() {}

  /** What the client sends: {@code start} uses content, version and env; {@code input}, value. */
  record Inbound(
      String type, String content, String version, Map<String, String> env, String value) {

    Inbound {
      env = env == null ? Map.of() : env;
    }
  }

  record Output(String type, String line) {
    Output(String line) {
      this("output", line);
    }
  }

  record InputRequested(String type, String prompt) {
    InputRequested(String prompt) {
      this("input-requested", prompt);
    }
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  record Finished(String type, String result, Violation error) {

    static Finished of(Violation error) {
      return new Finished("finished", error == null ? "success" : "error", error);
    }
  }
}
