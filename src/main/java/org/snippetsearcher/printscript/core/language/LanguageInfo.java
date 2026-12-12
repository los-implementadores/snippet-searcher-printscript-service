package org.snippetsearcher.printscript.core.language;

import java.util.List;

/**
 * What a {@link LanguageEngine} says about its language (#48).
 *
 * @param name as the other services and the UI know it, such as {@code printscript}
 * @param extension of a snippet file, without the dot, such as {@code ps}
 * @param versions the versions a snippet can be written in, oldest first. They come from the
 *     library, so a release that adds one shows up here alone
 */
public record LanguageInfo(String name, String extension, List<String> versions) {

  public LanguageInfo {
    if (versions.isEmpty()) {
      throw new IllegalArgumentException("A language has at least one version");
    }
    versions = List.copyOf(versions);
  }

  /** The newest version: the one a new snippet is proposed with. */
  public String defaultVersion() {
    return versions.getLast();
  }
}
