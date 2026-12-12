package org.snippetsearcher.printscript.feature.testing.api;

/**
 * One line the snippet printed, sent as soon as it prints it ({@code event: output} of {@code POST
 * /tests/run/stream}).
 */
public record TestOutputEvent(String line) {}
