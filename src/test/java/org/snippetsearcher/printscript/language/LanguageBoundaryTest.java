package org.snippetsearcher.printscript.language;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** PrintScript stays behind {@link LanguageEngine}: only {@code language/} may import it. */
class LanguageBoundaryTest {

  private static final Path SOURCES = Path.of("src/main/java");
  private static final Path LANGUAGE = SOURCES.resolve("org/snippetsearcher/printscript/language");

  @Test
  void onlyTheLanguagePackageImportsPrintScript() throws IOException {
    List<Path> offenders;
    try (Stream<Path> files = Files.walk(SOURCES)) {
      offenders =
          files
              .filter(file -> file.toString().endsWith(".java"))
              .filter(file -> !file.startsWith(LANGUAGE))
              .filter(LanguageBoundaryTest::importsPrintScript)
              .toList();
    }

    assertThat(offenders).isEmpty();
  }

  private static boolean importsPrintScript(Path file) {
    try {
      return Files.readString(file).contains("org.printscript.");
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
