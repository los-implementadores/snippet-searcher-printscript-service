package org.snippetsearcher.printscript.core.rules;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A rule as the UI shows it: {@code {id, name, isActive, value?}}.
 *
 * @param id the engine's key for the rule
 * @param name what the UI shows; on a {@code PUT} it is ignored
 * @param isActive whether the rule applies
 * @param value its number, text or boolean; absent for a rule that is only on or off
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Rule(String id, String name, Boolean isActive, Object value) {}
