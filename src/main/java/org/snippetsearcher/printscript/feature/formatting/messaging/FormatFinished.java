package org.snippetsearcher.printscript.feature.formatting.messaging;

import org.snippetsearcher.printscript.core.storage.ContentKey;

/**
 * {@code format-finished} to {@code printscript.out}: one revision of a snippet was formatted and
 * written under {@code formattedKey}.
 *
 * @param revision the one received, so snippets can discard results of older revisions
 * @param formattedKey exactly the key received: snippets checks it is the one it gave for that
 *     revision
 */
public record FormatFinished(String snippetId, long revision, ContentKey formattedKey) {

  public static final String TYPE = "format-finished";
}
