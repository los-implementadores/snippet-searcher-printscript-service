package org.snippetsearcher.printscript.feature.linting.messaging;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.snippetsearcher.printscript.core.storage.ContentKey;

/**
 * {@code snippet-saved} from {@code snippets.out}: a snippet was created or edited. It is linted
 * with {@code lintRevision}; {@code formatRevision} is for formatting (#10).
 *
 * @param contentKey where the code is in the asset service (claim check)
 * @param content the code itself, while snippets still sends it; used only without {@code
 *     contentKey}
 */
public record SnippetSaved(
    @NotBlank String snippetId,
    @NotBlank String ownerId,
    @NotBlank String language,
    @NotBlank String version,
    @Valid ContentKey contentKey,
    String content,
    @NotNull Long lintRevision,
    Long formatRevision) {

  @AssertTrue(message = "must have contentKey or content")
  boolean isCodePresent() {
    return contentKey != null || content != null;
  }
}
