package org.snippetsearcher.printscript.feature.language.api;

import java.util.List;

/**
 * The language's metadata, for the snippets service ({@code GET /languages}) and the UI.
 *
 * @param language its name, such as {@code printscript}
 * @param versions the versions a snippet can use, oldest first
 * @param extension of a snippet file, without the dot, such as {@code ps}
 * @param defaultVersion the newest version, the one a new snippet is proposed with
 */
public record LanguageResponse(
    String language, List<String> versions, String extension, String defaultVersion) {}
