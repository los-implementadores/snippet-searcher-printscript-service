package org.snippetsearcher.printscript.feature.linting.messaging;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.snippetsearcher.printscript.core.storage.ContentKey;

/**
 * {@code snippet-needs-lint} from {@code snippets.out}: snippets asks to lint a snippet again
 * because its owner's rules or the parser changed.
 *
 * @param contentKey where the code is in the asset service (claim check)
 * @param content the code itself, while snippets still sends it; used only without {@code
 *     contentKey}
 */
public record SnippetNeedsLint(
    @NotBlank String snippetId,
    @NotBlank String ownerId,
    @NotBlank String language,
    @NotBlank String version,
    @Valid ContentKey contentKey,
    String content,
    @NotNull Long revision) {

  @AssertTrue(message = "must have contentKey or content")
  boolean isCodePresent() {
    return contentKey != null || content != null;
  }
}
