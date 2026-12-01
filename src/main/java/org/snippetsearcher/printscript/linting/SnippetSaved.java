package org.snippetsearcher.printscript.linting;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * {@code snippet-saved} from {@code snippets.out}: a snippet was created or edited. It is linted
 * with {@code lintRevision}; {@code formatRevision} is for formatting (#10).
 */
public record SnippetSaved(
    @NotBlank String snippetId,
    @NotBlank String ownerId,
    @NotBlank String language,
    @NotBlank String version,
    @NotNull String content,
    @NotNull Long lintRevision,
    Long formatRevision) {}
