package org.snippetsearcher.printscript.feature.formatting.api;

/**
 * What the UI shows in the editor ({@code formatSnippet(content): string}).
 *
 * @param content the snippet formatted with the user's rules
 */
public record FormatResponse(String content) {}
