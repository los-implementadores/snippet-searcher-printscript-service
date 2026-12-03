package org.snippetsearcher.printscript.feature.validation.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * A snippet to validate. An empty {@code content} is a valid request (and an empty snippet); a
 * missing one is a malformed request.
 *
 * @param version the PrintScript version, such as {@code 1.0} or {@code 1.1}
 */
public record ValidationRequest(@NotNull String content, @NotBlank String version) {}
