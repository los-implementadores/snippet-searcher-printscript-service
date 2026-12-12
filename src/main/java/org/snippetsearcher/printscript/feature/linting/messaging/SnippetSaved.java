package org.snippetsearcher.printscript.feature.linting.messaging;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.snippetsearcher.printscript.core.storage.ContentKey;

/**
 * {@code snippet-saved} from {@code snippets.out}: a snippet was created or edited. It is linted
 * with {@code lintRevision}; {@code formatRevision} is for formatting (#10).
 *
 * @param contentKey where the code is in the asset service (claim check); required
 */
public record SnippetSaved(
    @NotBlank String snippetId,
    @NotBlank String ownerId,
    @NotBlank String language,
    @NotBlank String version,
    @Valid @NotNull ContentKey contentKey,
    @NotNull Long lintRevision,
    Long formatRevision) {}
