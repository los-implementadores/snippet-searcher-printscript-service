package org.snippetsearcher.printscript.feature.formatting.messaging;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.snippetsearcher.printscript.core.storage.ContentKey;

/**
 * {@code snippet-needs-format} from {@code snippets.out}: snippets asks to format a snippet again
 * because its owner's formatting rules changed.
 *
 * @param contentKey where the code is in the asset service (claim check)
 * @param formattedKey where to write the formatted code; without it, the result goes in the event
 * @param content the code itself, while snippets still sends it; used only without {@code
 *     contentKey}
 */
public record SnippetNeedsFormat(
    @NotBlank String snippetId,
    @NotBlank String ownerId,
    @NotBlank String language,
    @NotBlank String version,
    @Valid ContentKey contentKey,
    @Valid ContentKey formattedKey,
    String content,
    @NotNull Long revision) {

  @AssertTrue(message = "must have contentKey or content")
  boolean isCodePresent() {
    return contentKey != null || content != null;
  }
}
