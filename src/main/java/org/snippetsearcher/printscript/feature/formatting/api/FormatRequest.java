package org.snippetsearcher.printscript.feature.formatting.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * A snippet to format. An empty {@code content} is a valid request (and formats to an empty
 * snippet); a missing one is a malformed request.
 *
 * @param version the PrintScript version, such as {@code 1.0} or {@code 1.1}
 */
public record FormatRequest(@NotNull String content, @NotBlank String version) {}
