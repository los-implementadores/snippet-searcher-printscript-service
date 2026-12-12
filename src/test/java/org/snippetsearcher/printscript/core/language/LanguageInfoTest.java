package org.snippetsearcher.printscript.core.language;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class LanguageInfoTest {

  @Test
  void theDefaultVersionIsTheNewest() {
    assertThat(new LanguageInfo("printscript", "ps", List.of("1.0", "1.1", "1.2")).defaultVersion())
        .isEqualTo("1.2");
  }

  @Test
  void needsAtLeastOneVersion() {
    assertThatThrownBy(() -> new LanguageInfo("printscript", "ps", List.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void keepsItsOwnCopyOfTheVersions() {
    List<String> versions = new ArrayList<>(List.of("1.0"));
    LanguageInfo language = new LanguageInfo("printscript", "ps", versions);

    versions.add("1.1");

    assertThat(language.versions()).containsExactly("1.0");
  }
}
