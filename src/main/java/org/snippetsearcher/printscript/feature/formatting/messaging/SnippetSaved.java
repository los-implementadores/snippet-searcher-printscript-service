package org.snippetsearcher.printscript.feature.formatting.messaging;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.snippetsearcher.printscript.core.storage.ContentKey;

/**
 * {@code snippet-saved} from {@code snippets.out}, as formatting reads it: a snippet was created or
 * edited, and is formatted with {@code formatRevision}. Linting reads the same event with its own
 * record: features don't share classes.
 *
 * @param contentKey where the code is in the asset service (claim check)
 * @param formattedKey where to write the formatted code; without it, the result goes in the event
 * @param content the code itself, while snippets still sends it; used only without {@code
 *     contentKey}
 */
public record SnippetSaved(
    @NotBlank String snippetId,
    @NotBlank String ownerId,
    @NotBlank String language,
    @NotBlank String version,
    @Valid ContentKey contentKey,
    @Valid ContentKey formattedKey,
    String content,
    @NotNull Long formatRevision) {

  @AssertTrue(message = "must have contentKey or content")
  boolean isCodePresent() {
    return contentKey != null || content != null;
  }
}
