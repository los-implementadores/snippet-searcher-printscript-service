package org.snippetsearcher.printscript.feature.formatting.messaging;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.snippetsearcher.printscript.core.storage.ContentKey;

/**
 * {@code snippet-saved} from {@code snippets.out}, as formatting reads it: a snippet was created or
 * edited, and is formatted with {@code formatRevision}. Linting reads the same event with its own
 * record: features don't share classes.
 *
 * @param contentKey where the code is in the asset service (claim check); required
 * @param formattedKey where to write the formatted code; required
 */
public record SnippetSaved(
    @NotBlank String snippetId,
    @NotBlank String ownerId,
    @NotBlank String language,
    @NotBlank String version,
    @Valid @NotNull ContentKey contentKey,
    @Valid @NotNull ContentKey formattedKey,
    @NotNull Long formatRevision) {}
