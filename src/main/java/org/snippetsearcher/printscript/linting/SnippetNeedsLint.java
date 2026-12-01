package org.snippetsearcher.printscript.linting;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * {@code snippet-needs-lint} from {@code snippets.out}: snippets asks to lint a snippet again
 * because its owner's rules or the parser changed.
 */
public record SnippetNeedsLint(
    @NotBlank String snippetId,
    @NotBlank String ownerId,
    @NotBlank String language,
    @NotBlank String version,
    @NotNull String content,
    @NotNull Long revision) {}
