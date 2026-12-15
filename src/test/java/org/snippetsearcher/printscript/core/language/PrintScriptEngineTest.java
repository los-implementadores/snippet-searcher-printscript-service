package org.snippetsearcher.printscript.core.language;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class PrintScriptEngineTest {

  private final PrintScriptEngine engine = new PrintScriptEngine();

  @Test
  void knowsTheReleaseOfPrintScriptOnTheClasspath() {
    // printScriptVersion from build.gradle.kts, filled in by processResources
    assertThat(engine.engineVersion()).matches("\\d+\\.\\d+\\.\\d+").doesNotContain("SNAPSHOT");
  }

  @Nested
  class Metadata {

    @Test
    void knowsTheLanguageAndItsExtension() {
      assertThat(engine.language().name()).isEqualTo("printscript");
      assertThat(engine.language().extension()).isEqualTo("ps");
    }

    @Test
    void supportsTheVersionsOfTheLibraryOldestFirst() {
      assertThat(engine.language().versions()).containsExactly("1.0", "1.1");
    }

    @Test
    void proposesTheNewestVersion() {
      assertThat(engine.language().defaultVersion()).isEqualTo("1.1");
    }

    @Test
    void anUnknownVersionListsTheSupportedOnes() {
      assertThatThrownBy(() -> engine.validate("println(1);", "9.9"))
          .isInstanceOf(UnsupportedVersionException.class)
          .hasMessage(
              "Unknown PrintScript version: 9.9. Supported: "
                  + String.join(", ", engine.language().versions()));
    }
  }

  @Nested
  class Validate {

    @Test
    void acceptsAValidSnippet() {
      assertThat(engine.validate("let x: number = 5;\nprintln(x);\n", "1.0")).isEmpty();
    }

    @Test
    void reportsASyntaxErrorWithItsPosition() {
      List<Violation> violations =
          engine.validate("let x: number = 5;\nlet y: number = ;\n", "1.0");

      assertThat(violations)
          .singleElement()
          .satisfies(
              violation -> {
                assertThat(violation.rule()).isEqualTo(LanguageEngine.SYNTAX_ERROR);
                assertThat(violation.line()).isEqualTo(2);
                assertThat(violation.column()).isPositive();
                assertThat(violation.message()).isNotBlank();
              });
    }

    @Test
    void reportsASemanticError() {
      assertThat(engine.validate("let x: number = \"hello\";\n", "1.0"))
          .singleElement()
          .extracting(Violation::rule)
          .isEqualTo(LanguageEngine.SEMANTIC_ERROR);
    }

    @Test
    void stopsAtTheFirstError() {
      assertThat(engine.validate("let x: number = \"a\";\nlet y: string = 1;\n", "1.0")).hasSize(1);
    }

    @Test
    void rejects11ConstructsIn10() {
      assertThat(engine.validate("const x: number = 1;\n", "1.0")).hasSize(1);
      assertThat(engine.validate("const x: number = 1;\n", "1.1")).isEmpty();
    }

    @Test
    void acceptsConditionalsAndBooleansIn11() {
      String snippet = "const ok: boolean = true;\nif (ok) {\n  println(\"yes\");\n}\n";

      assertThat(engine.validate(snippet, "1.1")).isEmpty();
    }

    @Test
    void rejectsAnUnknownVersion() {
      assertThatThrownBy(() -> engine.validate("println(1);", "9.9"))
          .isInstanceOf(UnsupportedVersionException.class)
          .hasMessageContaining("9.9");
    }
  }

  @Nested
  class Lint {

    @Test
    void reportsTheRuleEachViolationBreaks() {
      String snippet = "let my_name: string = \"a\";\nprintln(my_name + \"b\");\n";

      List<Violation> violations = engine.lint(snippet, "1.0", engine.defaultLintRules());

      assertThat(violations).extracting(Violation::rule).doesNotContainNull().hasSizeGreaterThan(1);
      assertThat(violations).extracting(Violation::line).containsOnly(1, 2);
    }

    @Test
    void appliesNoRuleWithAnEmptyConfiguration() {
      String snippet = "let my_name: string = \"a\";\nprintln(my_name + \"b\");\n";

      assertThat(engine.lint(snippet, "1.0", Map.of())).isEmpty();
    }

    @Test
    void returnsTheErrorWhenTheSnippetDoesNotCompile() {
      assertThat(engine.lint("let x: number = ;", "1.0", engine.defaultLintRules()))
          .singleElement()
          .extracting(Violation::rule)
          .isEqualTo(LanguageEngine.SYNTAX_ERROR);
    }

    @Test
    void readsTheSnippetFromAReader() {
      String snippet = "let my_name: string = \"a\";\nprintln(my_name + \"b\");\n";

      assertThat(engine.lint(new StringReader(snippet), "1.0", engine.defaultLintRules()))
          .isEqualTo(engine.lint(snippet, "1.0", engine.defaultLintRules()));
    }

    @Test
    void aReaderThatFailsIsNotAnErrorOfTheSnippet() {
      Reader failsHalfway = failingAfter("let x: number");

      assertThatThrownBy(() -> engine.lint(failsHalfway, "1.0", engine.defaultLintRules()))
          .isInstanceOf(UncheckedIOException.class)
          .hasRootCauseMessage("Read timed out");
    }
  }

  @Nested
  class Format {

    @Test
    void readsAndWritesAsItGoes() {
      StringWriter target = new StringWriter();

      engine.format(
          new StringReader("let x:number=5;println(x);"),
          "1.0",
          engine.defaultFormatRules(),
          target);

      assertThat(target.toString()).contains("let x: number = 5;\n").contains("println(x);");
    }

    @Test
    void aReaderThatFailsIsNotAnInvalidSnippet() {
      Reader failsHalfway = failingAfter("let x: number");

      assertThatThrownBy(() -> engine.format(failsHalfway, "1.0", Map.of(), new StringWriter()))
          .isInstanceOf(UncheckedIOException.class);
    }

    @Test
    void formatsWithTheDefaultRules() {
      String formatted =
          engine.format("let x:number=5;println(x);", "1.0", engine.defaultFormatRules());

      assertThat(formatted).contains("let x: number = 5;\n").contains("println(x);");
    }

    @Test
    void failsWhenTheSnippetDoesNotCompile() {
      assertThatThrownBy(() -> engine.format("let x: number = ;", "1.0", Map.of()))
          .isInstanceOfSatisfying(
              InvalidSnippetException.class,
              e -> assertThat(e.getViolation().rule()).isEqualTo(LanguageEngine.SYNTAX_ERROR));
    }

    @Test
    void rejectsARuleWithAValueItDoesNotAccept() {
      assertThatThrownBy(() -> engine.format("println(1);", "1.0", Map.of("indentSize", "four")))
          .isInstanceOf(InvalidRulesException.class);
    }
  }

  @Nested
  class CheckRules {

    @Test
    void acceptsTheDefaultRules() {
      assertThatCode(() -> engine.checkLintRules(engine.defaultLintRules()))
          .doesNotThrowAnyException();
      assertThatCode(() -> engine.checkFormatRules(engine.defaultFormatRules()))
          .doesNotThrowAnyException();
    }

    @Test
    void rejectsAnUnknownNamingConvention() {
      Map<String, Object> rules =
          Map.of("activeNamingConvention", true, "namingConventionFormat", "PascalCase");

      assertThatThrownBy(() -> engine.checkLintRules(rules))
          .isInstanceOf(InvalidRulesException.class)
          .hasMessageContaining("PascalCase");
    }

    @Test
    void rejectsAFormattingRuleWithAValueItDoesNotAccept() {
      assertThatThrownBy(() -> engine.checkFormatRules(Map.of("indentSize", "four")))
          .isInstanceOf(InvalidRulesException.class);
    }
  }

  @Nested
  class Run {

    @Test
    void returnsWhatTheSnippetPrints() {
      ExecutionResult result =
          engine.run("println(1 + 2);\nprintln(\"a\");\n", "1.0", List.of(), Map.of());

      assertThat(result.succeeded()).isTrue();
      assertThat(result.outputs()).containsExactly("3", "a");
    }

    @Test
    void tellsEachLineAsSoonAsItIsPrinted() {
      List<String> told = new ArrayList<>();

      ExecutionResult result =
          engine.run(
              "const n: number = readInput(\"N?\");\nprintln(n + 1);\n",
              "1.1",
              List.of("4"),
              Map.of(),
              told::add);

      assertThat(told).containsExactly("N?", "5").isEqualTo(result.outputs());
    }

    @Test
    void stopsAndThrowsWhenTheListenerFails() {
      List<String> told = new ArrayList<>();

      assertThatThrownBy(
              () ->
                  engine.run(
                      "println(1);\nprintln(2);\n",
                      "1.0",
                      List.of(),
                      Map.of(),
                      line -> {
                        told.add(line);
                        throw new IllegalStateException("client gone");
                      }))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("client gone");
      assertThat(told).containsExactly("1");
    }

    @Test
    void requireVersionRejectsAnUnknownVersion() {
      engine.requireVersion("1.1");

      assertThatThrownBy(() -> engine.requireVersion("9.9"))
          .isInstanceOf(UnsupportedVersionException.class);
    }

    @Test
    void readsInputsAndEnvironmentIn11() {
      String snippet =
          "const name: string = readInput(\"Name?\");\n"
              + "println(\"Hi \" + name);\n"
              + "println(readEnv(\"GREETING\"));\n";

      ExecutionResult result =
          engine.run(snippet, "1.1", List.of("Ana"), Map.of("GREETING", "hello"));

      assertThat(result.succeeded()).isTrue();
      assertThat(result.outputs()).contains("Hi Ana", "hello");
    }

    @Test
    void keepsTheOutputBeforeAnError() {
      ExecutionResult result =
          engine.run("println(\"before\");\nlet x: number = \"a\";\n", "1.0", List.of(), Map.of());

      assertThat(result.outputs()).containsExactly("before");
      assertThat(result.errors()).singleElement().extracting(Violation::line).isEqualTo(2);
    }

    @Test
    void failsWhenItReadsMoreInputsThanThereAre() {
      ExecutionResult result =
          engine.run(
              "const n: string = readInput(\"Name?\");\nprintln(n);\n", "1.1", List.of(), Map.of());

      assertThat(result.outputs()).containsExactly("Name?");
      assertThat(result.errors())
          .singleElement()
          .extracting(Violation::rule)
          .isEqualTo(LanguageEngine.RUNTIME_ERROR);
    }

    @Test
    void readEnvDoesNotSeeTheProcessEnvironment() {
      assertThat(System.getenv("PATH")).isNotBlank();

      ExecutionResult result =
          engine.run("println(readEnv(\"PATH\"));\n", "1.1", List.of(), Map.of());

      assertThat(result.outputs()).isEmpty();
      assertThat(result.errors())
          .singleElement()
          .extracting(Violation::message)
          .asString()
          .contains("not defined")
          .doesNotContain(System.getenv("PATH"));
    }

    @Test
    void stopsAfterTheMaximumNumberOfOutputs() {
      PrintScriptEngine limited = new PrintScriptEngine(new ExecutionLimits(null, 2, null));

      ExecutionResult result =
          limited.run("println(1);\nprintln(2);\nprintln(3);\n", "1.0", List.of(), Map.of());

      assertThat(result.outputs()).containsExactly("1", "2");
      assertThat(result.errors())
          .singleElement()
          .extracting(Violation::rule)
          .isEqualTo(LanguageEngine.OUTPUT_LIMIT);
    }

    @Test
    void stopsASnippetThatTakesTooLong() {
      PrintScriptEngine limited =
          new PrintScriptEngine(new ExecutionLimits(Duration.ofMillis(1), 1_000_000, null));
      String longSnippet = "println(1 + 2 * 3);\n".repeat(50_000);

      ExecutionResult result = limited.run(longSnippet, "1.0", List.of(), Map.of());

      assertThat(result.errors())
          .singleElement()
          .extracting(Violation::rule)
          .isEqualTo(LanguageEngine.TIMEOUT);
    }
  }

  @Test
  void exposesTheDefaultRules() {
    assertThat(engine.defaultLintRules()).isNotEmpty().containsValue("camelCase");
    assertThat(engine.defaultFormatRules()).containsEntry("indentSize", 4);
  }

  @Test
  void describesItsRulesWithTheKeysOfTheirValues() {
    assertThat(engine.lintRuleSpecs())
        .contains(
            new RuleSpec(
                "activeNamingConvention", RuleSpec.ValueType.TEXT, "namingConventionFormat"),
            RuleSpec.flag("activeUnusedVariables"));
    assertThat(engine.formatRuleSpecs())
        .contains(
            new RuleSpec("indentSize", RuleSpec.ValueType.INTEGER, "indentSize"),
            new RuleSpec("spaceBeforeColon", RuleSpec.ValueType.BOOLEAN, "spaceBeforeColon"),
            RuleSpec.flag("if-brace-same-line"));
  }

  /** Reads {@code text} and then fails, like a connection that drops halfway. */
  private static Reader failingAfter(String text) {
    return new Reader() {
      private final Reader start = new StringReader(text);

      @Override
      public int read(char[] buffer, int offset, int length) throws IOException {
        int read = start.read(buffer, offset, length);
        if (read < 0) {
          throw new IOException("Read timed out");
        }
        return read;
      }

      @Override
      public void close() {
        // Nothing to release
      }
    };
  }
}
