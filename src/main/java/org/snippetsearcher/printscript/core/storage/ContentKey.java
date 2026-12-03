package org.snippetsearcher.printscript.core.storage;

import jakarta.validation.constraints.NotBlank;

/**
 * Where a snippet's code is in the course's asset service. The snippets service owns the bucket and
 * builds the keys: this service only uses the ones it receives in events, and never builds one.
 */
public record ContentKey(@NotBlank String container, @NotBlank String key) {}
